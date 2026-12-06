using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Windows.Forms;

namespace DualSensePCBridge;

public sealed class GameLibraryForm : Form
{
    private static readonly string[] Categories =
    {
        "Ação", "Corrida", "RPG", "Esportes", "Online", "Tiro", "Aventura", "Outros"
    };

    private readonly GameLibraryService _library;
    private readonly ListView _gamesList;
    private readonly ListBox _foldersList;

    public GameLibraryForm(GameLibraryService library)
    {
        _library = library;

        Text = "Biblioteca de Jogos — Hub PlayStation (Celular)";
        ClientSize = new Size(860, 560);
        MinimumSize = new Size(760, 480);
        StartPosition = FormStartPosition.CenterParent;
        BackColor = Color.FromArgb(14, 17, 24);
        ForeColor = Color.White;
        Font = new Font("Segoe UI", 9.5f);

        var topPanel = new FlowLayoutPanel
        {
            Dock = DockStyle.Top,
            Height = 48,
            Padding = new Padding(12, 8, 12, 6),
            BackColor = Color.FromArgb(20, 26, 38)
        };

        Button MakeTopBtn(string text, Color bg, EventHandler onClick)
        {
            var b = new Button
            {
                Text = text,
                AutoSize = true,
                Height = 32,
                FlatStyle = FlatStyle.Flat,
                BackColor = bg,
                ForeColor = Color.White,
                Margin = new Padding(0, 0, 8, 0),
                Padding = new Padding(8, 0, 8, 0)
            };
            b.FlatAppearance.BorderSize = 0;
            b.Click += onClick;
            return b;
        }

        topPanel.Controls.Add(MakeTopBtn("+ Adicionar Jogo (.exe)", Color.FromArgb(0, 120, 255), (_, _) => AddExeGames()));
        topPanel.Controls.Add(MakeTopBtn("+ Adicionar Pasta de Jogos", Color.FromArgb(16, 124, 16), (_, _) => AddWatchFolder()));
        topPanel.Controls.Add(MakeTopBtn("Importar Steam (Capas HD)", Color.FromArgb(42, 64, 108), (_, _) => ScanSteam()));
        topPanel.Controls.Add(MakeTopBtn("Reescanear Pastas", Color.FromArgb(44, 52, 70), (_, _) =>
        {
            int added = _library.RescanWatchFolders();
            RefreshUi();
            MessageBox.Show(this, $"Escaneamento concluído. {added} novo(s) jogo(s) adicionado(s).", "Hub PS5");
        }));

        // Watched folders panel
        var folderGroup = new GroupBox
        {
            Text = "Pastas Monitoradas (você pode adicionar vários caminhos de jogos)",
            ForeColor = Color.FromArgb(160, 200, 240),
            Dock = DockStyle.Top,
            Height = 104,
            Padding = new Padding(8)
        };
        _foldersList = new ListBox
        {
            Dock = DockStyle.Fill,
            BackColor = Color.FromArgb(20, 25, 36),
            ForeColor = Color.FromArgb(220, 232, 248),
            BorderStyle = BorderStyle.FixedSingle
        };
        var btnRemoveFolder = new Button
        {
            Text = "Remover Pasta",
            Dock = DockStyle.Right,
            Width = 130,
            FlatStyle = FlatStyle.Flat,
            BackColor = Color.FromArgb(95, 36, 46),
            ForeColor = Color.White
        };
        btnRemoveFolder.FlatAppearance.BorderSize = 0;
        btnRemoveFolder.Click += (_, _) =>
        {
            if (_foldersList.SelectedItem is string f)
            {
                _library.RemoveWatchFolder(f);
                RefreshUi();
            }
        };
        folderGroup.Controls.Add(_foldersList);
        folderGroup.Controls.Add(btnRemoveFolder);

        // Games ListView
        _gamesList = new ListView
        {
            Dock = DockStyle.Fill,
            View = View.Details,
            FullRowSelect = true,
            GridLines = true,
            BackColor = Color.FromArgb(18, 22, 32),
            ForeColor = Color.White
        };
        _gamesList.Columns.Add("Jogo", 230);
        _gamesList.Columns.Add("Categoria", 95);
        _gamesList.Columns.Add("Origem", 70);
        _gamesList.Columns.Add("Caminho do Executável", 340);
        _gamesList.Columns.Add("Capa", 90);

        // Bottom actions
        var bottomPanel = new FlowLayoutPanel
        {
            Dock = DockStyle.Bottom,
            Height = 48,
            Padding = new Padding(12, 8, 12, 8),
            BackColor = Color.FromArgb(20, 26, 38)
        };
        bottomPanel.Controls.Add(MakeTopBtn("Editar Nome / Categoria", Color.FromArgb(44, 52, 70), (_, _) => EditSelectedGame()));
        bottomPanel.Controls.Add(MakeTopBtn("Escolher Capa (.jpg/.png)", Color.FromArgb(44, 52, 70), (_, _) => PickArtwork(isHero: false)));
        bottomPanel.Controls.Add(MakeTopBtn("Escolher Fundo Hero", Color.FromArgb(44, 52, 70), (_, _) => PickArtwork(isHero: true)));
        bottomPanel.Controls.Add(MakeTopBtn("Testar Abrir", Color.FromArgb(16, 124, 16), (_, _) => TestLaunchSelected()));
        bottomPanel.Controls.Add(MakeTopBtn("Remover Jogo", Color.FromArgb(145, 42, 56), (_, _) => RemoveSelectedGame()));

        Controls.Add(_gamesList);
        Controls.Add(folderGroup);
        Controls.Add(topPanel);
        Controls.Add(bottomPanel);

        RefreshUi();
    }

    private void RefreshUi()
    {
        _foldersList.Items.Clear();
        foreach (string f in _library.GetWatchFoldersSnapshot())
        {
            _foldersList.Items.Add(f);
        }

        _gamesList.Items.Clear();
        foreach (var g in _library.GetGamesSnapshot())
        {
            var item = new ListViewItem(g.Name) { Tag = g };
            item.SubItems.Add(g.Category);
            item.SubItems.Add(g.Source);
            item.SubItems.Add(g.ExecutablePath);
            item.SubItems.Add(string.IsNullOrEmpty(g.CoverPath) ? "Ícone .exe" : "Custom/HD");
            _gamesList.Items.Add(item);
        }
    }

    private GameEntry? SelectedGame => _gamesList.SelectedItems.Count > 0
        ? _gamesList.SelectedItems[0].Tag as GameEntry
        : null;

    private void AddExeGames()
    {
        using var ofd = new OpenFileDialog
        {
            Title = "Escolha um ou mais executáveis de jogos (.exe / .lnk)",
            Filter = "Jogos / Executáveis (*.exe;*.lnk;*.bat)|*.exe;*.lnk;*.bat|Todos os arquivos (*.*)|*.*",
            Multiselect = true
        };
        if (ofd.ShowDialog(this) != DialogResult.OK) return;

        foreach (string file in ofd.FileNames)
        {
            string defaultName = Path.GetFileNameWithoutExtension(file);
            _library.AddManualGame(defaultName, file);
        }
        RefreshUi();
    }

    private void AddWatchFolder()
    {
        using var fbd = new FolderBrowserDialog
        {
            Description = "Escolha uma pasta com vários jogos (ex: D:\\Jogos)"
        };
        if (fbd.ShowDialog(this) != DialogResult.OK) return;
        int added = _library.AddWatchFolder(fbd.SelectedPath);
        RefreshUi();
        MessageBox.Show(this, $"Pasta adicionada! {added} jogo(s) encontrado(s).", "Hub PS5");
    }

    private void ScanSteam()
    {
        int added = _library.ImportSteamGames();
        RefreshUi();
        MessageBox.Show(this, $"Steam escaneada: {added} jogo(s) importado(s) ou atualizado(s).", "Hub PS5");
    }

    private void EditSelectedGame()
    {
        var g = SelectedGame;
        if (g == null) return;

        using var dlg = new Form
        {
            Text = "Editar Jogo",
            ClientSize = new Size(420, 170),
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false,
            MinimizeBox = false,
            BackColor = Color.FromArgb(20, 25, 36),
            ForeColor = Color.White
        };
        var txtName = new TextBox { Text = g.Name, Location = new Point(16, 32), Width = 384 };
        var cbCat = new ComboBox
        {
            Location = new Point(16, 84),
            Width = 384,
            DropDownStyle = ComboBoxStyle.DropDownList
        };
        cbCat.Items.AddRange(Categories.Cast<object>().ToArray());
        int idx = Array.IndexOf(Categories, g.Category);
        cbCat.SelectedIndex = idx >= 0 ? idx : 0;

        var btnOk = new Button
        {
            Text = "Salvar",
            DialogResult = DialogResult.OK,
            Location = new Point(310, 124),
            Width = 90,
            FlatStyle = FlatStyle.Flat,
            BackColor = Color.FromArgb(0, 120, 255),
            ForeColor = Color.White
        };
        dlg.Controls.Add(new Label { Text = "Nome do Jogo:", Location = new Point(16, 12), AutoSize = true });
        dlg.Controls.Add(txtName);
        dlg.Controls.Add(new Label { Text = "Categoria:", Location = new Point(16, 64), AutoSize = true });
        dlg.Controls.Add(cbCat);
        dlg.Controls.Add(btnOk);
        dlg.AcceptButton = btnOk;

        if (dlg.ShowDialog(this) == DialogResult.OK)
        {
            g.Name = string.IsNullOrWhiteSpace(txtName.Text) ? g.Name : txtName.Text.Trim();
            g.Category = cbCat.SelectedItem?.ToString() ?? g.Category;
            _library.UpdateGame(g);
            RefreshUi();
        }
    }

    private void PickArtwork(bool isHero)
    {
        var g = SelectedGame;
        if (g == null) return;

        using var ofd = new OpenFileDialog
        {
            Title = isHero ? "Escolher Imagem de Fundo (Hero)" : "Escolher Capa do Jogo",
            Filter = "Imagens (*.jpg;*.jpeg;*.png;*.webp)|*.jpg;*.jpeg;*.png;*.webp"
        };
        if (ofd.ShowDialog(this) != DialogResult.OK) return;

        if (isHero) g.HeroPath = ofd.FileName;
        else g.CoverPath = ofd.FileName;
        _library.UpdateGame(g);
        RefreshUi();
    }

    private void TestLaunchSelected()
    {
        var g = SelectedGame;
        if (g == null) return;
        _library.LaunchGame(g.Id, out string msg, out _);
        MessageBox.Show(this, msg, "Testar Jogo");
    }

    private void RemoveSelectedGame()
    {
        var g = SelectedGame;
        if (g == null) return;
        _library.RemoveGame(g.Id);
        RefreshUi();
    }
}
