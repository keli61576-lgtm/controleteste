package com.dualsense.virtualcontroller.hub

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.dualsense.virtualcontroller.R
import com.dualsense.virtualcontroller.ui.LandscapeDialogHelper
import com.google.android.material.button.MaterialButton
import java.io.File

object PcGameAddDialog {

    private val CATEGORIES = listOf("Ação", "Corrida", "RPG", "Esportes", "Online", "Tiro", "Aventura", "Outros")

    fun show(
        context: Context,
        pcIp: String,
        hubPort: Int,
        api: HubApiClient,
        onLibraryChanged: () -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        var currentBrowsePath = ""
        var parentBrowsePath: String? = null
        var selectedCategoryIdx = 0

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(4))
        }

        // 1. Steam 1-tap import + info
        val steamBtn = MaterialButton(context).apply {
            text = "Importar Jogos da Steam do PC (com Capas HD)"
            setBackgroundColor(Color.parseColor("#1D3E72"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setOnClickListener {
                text = "Escaneando Steam no PC..."
                api.scanSteam(pcIp, hubPort) { ok, added ->
                    text = "Importar Jogos da Steam do PC (com Capas HD)"
                    if (ok) {
                        Toast.makeText(context, "Steam: $added jogo(s) importado(s)!", Toast.LENGTH_SHORT).show()
                        onLibraryChanged()
                    } else {
                        Toast.makeText(context, "Falha ao escanear Steam no PC.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        root.addView(steamBtn)

        // 2. Manual / Selected EXE form
        root.addView(TextView(context).apply {
            text = "Adicionar Caminho do Executável (.exe) ou Escolher Abaixo"
            setTextColor(Color.parseColor("#66B5FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(4))
        })

        fun makeInput(hintText: String): EditText {
            return EditText(context).apply {
                hint = hintText
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#6E7B91"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1D2536"))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), Color.parseColor("#384766"))
                }
            }
        }

        val nameInput = makeInput("Nome do Jogo (ex: God of War)")
        val exeInput = makeInput("Caminho do .exe no PC (ex: D:\\Jogos\\GoW\\GoW.exe)")

        val catBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Categoria: ${CATEGORIES[selectedCategoryIdx]} (Tocar p/ Trocar)"
            setTextColor(Color.parseColor("#C7D4EA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener {
                selectedCategoryIdx = (selectedCategoryIdx + 1) % CATEGORIES.size
                text = "Categoria: ${CATEGORIES[selectedCategoryIdx]} (Tocar p/ Trocar)"
            }
        }

        val addExeBtn = MaterialButton(context).apply {
            text = "+ Adicionar Este Jogo ao Hub"
            setBackgroundColor(Color.parseColor("#0078FF"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setOnClickListener {
                val exe = exeInput.text?.toString().orEmpty().trim()
                val name = nameInput.text?.toString().orEmpty().trim()
                if (exe.isEmpty()) {
                    Toast.makeText(context, "Escolha ou digite o caminho do .exe!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                api.addGame(pcIp, hubPort, name, exe, CATEGORIES[selectedCategoryIdx]) { ok, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    if (ok) {
                        nameInput.setText("")
                        exeInput.setText("")
                        onLibraryChanged()
                    }
                }
            }
        }

        root.addView(nameInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(5) })
        root.addView(exeInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(5) })
        val actionFormRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        actionFormRow.addView(catBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actionFormRow.addView(addExeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        root.addView(actionFormRow)

        // 3. Remote PC File / Folder Browser (Touch-friendly)
        root.addView(TextView(context).apply {
            text = "Explorar Pastas do PC (Toque p/ abrir pasta ou selecionar .exe)"
            setTextColor(Color.parseColor("#2ECC71"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(0, dp(12), 0, dp(4))
        })

        val pathLabel = TextView(context).apply {
            text = "Pasta atual: Discos do PC"
            setTextColor(Color.parseColor("#DCE6F5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(4))
        }
        root.addView(pathLabel)

        val navRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val upBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "⬆ Voltar Pasta"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val addFolderBtn = MaterialButton(context).apply {
            text = "+ Adicionar Esta Pasta de Jogos"
            setBackgroundColor(Color.parseColor("#107C10"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        navRow.addView(upBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f))
        navRow.addView(addFolderBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginStart = dp(8) })
        root.addView(navRow)

        val entriesContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#18202E"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        root.addView(entriesContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })

        lateinit var loadBrowse: (String) -> Unit
        loadBrowse = { targetPath ->
            entriesContainer.removeAllViews()
            entriesContainer.addView(TextView(context).apply {
                text = "Carregando pastas do PC..."
                setTextColor(Color.parseColor("#8FA3C4"))
                setPadding(dp(6), dp(6), dp(6), dp(6))
            })
            api.browsePc(pcIp, hubPort, targetPath) { result ->
                entriesContainer.removeAllViews()
                result.onSuccess { res ->
                    currentBrowsePath = res.currentPath
                    parentBrowsePath = res.parentPath
                    pathLabel.text = if (currentBrowsePath.isEmpty()) "Pasta atual: Discos do PC" else "Pasta atual: $currentBrowsePath"
                    addFolderBtn.isEnabled = currentBrowsePath.isNotEmpty()
                    upBtn.isEnabled = parentBrowsePath != null

                    if (res.entries.isEmpty()) {
                        entriesContainer.addView(TextView(context).apply {
                            text = "Pasta vazia ou sem arquivos .exe"
                            setTextColor(Color.parseColor("#8E9CB3"))
                            setPadding(dp(6), dp(6), dp(6), dp(6))
                        })
                    } else {
                        res.entries.forEach { entry ->
                            val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                                text = if (entry.isDir) "📁 ${entry.name}" else "🎮 ${entry.name}"
                                setTextColor(if (entry.isDir) Color.parseColor("#DCE6F5") else Color.parseColor("#66E088"))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                setOnClickListener {
                                    if (entry.isDir) {
                                        loadBrowse(entry.fullPath)
                                    } else {
                                        exeInput.setText(entry.fullPath)
                                        if (nameInput.text.isNullOrBlank()) {
                                            val cleanTitle = entry.name.substringBeforeLast('.')
                                            nameInput.setText(cleanTitle)
                                        }
                                        Toast.makeText(context, "Executável selecionado! Confira o nome e toque em '+ Adicionar Este Jogo'.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            entriesContainer.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(3)
                            })
                        }
                    }
                }.onFailure { err ->
                    entriesContainer.addView(TextView(context).apply {
                        text = "Erro ao acessar pastas do PC: ${err.message}"
                        setTextColor(Color.parseColor("#FF6B7A"))
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                    })
                }
            }
        }

        upBtn.setOnClickListener {
            loadBrowse(parentBrowsePath ?: "")
        }
        addFolderBtn.setOnClickListener {
            if (currentBrowsePath.isNotEmpty()) {
                api.addWatchFolder(pcIp, hubPort, currentBrowsePath) { ok, count ->
                    if (ok) {
                        Toast.makeText(context, "Pasta adicionada! $count jogo(s) encontrado(s).", Toast.LENGTH_SHORT).show()
                        onLibraryChanged()
                    } else {
                        Toast.makeText(context, "Não foi possível adicionar a pasta.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        LandscapeDialogHelper.show(
            context = context,
            title = "Adicionar Jogos / Pastas do PC",
            bodyView = root,
            actions = listOf(LandscapeDialogHelper.ActionButton(context.getString(R.string.btn_close)))
        )

        loadBrowse("")
    }
}
