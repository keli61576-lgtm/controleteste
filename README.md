# DualSense Virtual Controller + Hub PlayStation & Streaming do PC (Android + Windows)

Transforme seu celular Android em um **Console / Hub PlayStation** conectado ao seu PC: navegue pelos seus jogos pelo toque na interface estilo PS5, adicione vários caminhos `.exe`, pastas de jogos ou importe da **Steam** com capas HD, e **toque no jogo para ele abrir no PC e já iniciar a tela (60 FPS NVENC) + som + controles transparentes na hora!**

---

## O que há de novo

1. **Hub PlayStation (Tela Inicial do APK):**
   - Ao abrir o app no celular, aparece a interface estilo **PS5 Home / Store** com relógio, filtros por categoria (`TODOS`, `AÇÃO`, `CORRIDA`, `RPG`, `ESPORTES`, `ONLINE`, `TIRO`, `AVENTURA`), carrossel horizontal de capas e papel de parede em tela cheia.
   - Toque em **1 jogo** para selecioná-lo e toque novamente (ou em **`✕ JOGAR`**) para abrir o `.exe` no PC e iniciar a transmissão + controles transparentes automaticamente.
   - Botão **`⌂` (Hub)** na barra superior do controle volta ao Hub PS5 (com opção de fechar o jogo no PC ou mantê-lo aberto).

2. **Múltiplos Caminhos de Jogos (Pelo Celular ou Pelo PC):**
   - **No PC (`DualSensePCBridge.exe` → botão "Biblioteca de Jogos"):** adicione quantos `.exe` quiser, **várias pastas de jogos** monitoradas (ex: `C:\Jogos`, `D:\Games`), capas personalizadas ou **Importar Steam (Capas HD)**.
   - **Direto no Celular (botão `+` no Hub PS5):** explore as pastas do seu PC com o dedo e adicione `.exe` individuais, pastas inteiras ou importe seus jogos da Steam sem tocar no mouse!

3. **Streaming de Tela (NVIDIA NVENC) + Áudio (WASAPI) + Modo Privacidade:**
   - Captura DXGI + `h264_nvenc` nítido até 1080p 60 FPS (16–35 Mbps) + áudio estéreo 48 kHz com baixa latência.
   - **Modo Privacidade no PC:** apaga a tela do PC (`Ctrl + Alt + F12` restaura) e muta os alto-falantes do Windows apenas enquanto você está jogando no celular; ao voltar para o Hub PS5, a tela e o som do PC voltam na hora!

---

## Como baixar e usar

1. Acesse **Actions**: https://github.com/keli61576-lgtm/controleteste/actions
2. No build verde mais recente, baixe:
   - **`DualSenseController-Android-APK`** → instale **`DualSenseVirtualController.apk`** no celular.
   - **`DualSensePCBridge-Windows-EXE`** → extraia o ZIP (`DualSensePCBridge.exe` + `ffmpeg.exe` juntos na mesma pasta).
3. Instale o **ViGEmBus** no Windows (1ª vez): https://github.com/nefarius/ViGEmBus/releases/latest
4. Abra o **`DualSensePCBridge.exe`** no PC (libere no **Firewall do Windows** para Redes Privadas).
5. Abra o **`DualSense Virtual`** no celular no mesmo **Wi-Fi (5 GHz recomendado)**: ele detecta o PC automaticamente, carrega seus jogos e você já pode clicar e jogar!
