package com.dualsense.virtualcontroller.hub

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Ps5HubView(context: Context) : FrameLayout(context) {

    interface Listener {
        fun onConnectPcClicked()
        fun onAddGameClicked()
        fun onRefreshClicked()
        fun onSettingsClicked()
        fun onOpenDesktopStreamClicked()
        fun onOpenControllerOnlyClicked()
        fun onScanSteamClicked()
        fun onLaunchGame(game: PcGameItem)
        fun onDeleteGame(game: PcGameItem)
    }

    companion object {
        private val CATEGORIES = listOf(
            "Todos", "Ação", "Corrida", "RPG", "Esportes", "Online", "Tiro", "Aventura", "Outros"
        )
    }

    var listener: Listener? = null

    private var apiClient: HubApiClient? = null
    private var pcIp: String? = null
    private var hubPort: Int = 45824
    private var pcConnectedName: String? = null

    private var allGames: List<PcGameItem> = emptyList()
    private var filteredGames: List<PcGameItem> = emptyList()
    private var selectedCategory: String = "Todos"
    private var selectedGameId: String? = null

    private val heroImageView: ImageView
    private val clockText: TextView
    private val pcStatusDot: View
    private val pcStatusText: TextView
    private val categoryRow: LinearLayout
    private val carouselContainer: LinearLayout
    private val emptyStateBox: LinearLayout
    private val emptyTitleText: TextView
    private val emptyDescText: TextView
    private val bottomBar: LinearLayout
    private val selectedTitleText: TextView
    private val selectedSubtitleText: TextView
    private val playGameBtn: MaterialButton
    private val launchingOverlay: FrameLayout
    private val launchingText: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val clockRunnable = object : Runnable {
        override fun run() {
            clockText.text = timeFormat.format(Date())
            handler.postDelayed(this, 15_000L)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    init {
        setBackgroundColor(Color.parseColor("#0A0D14"))

        // Layer 0: Full-bleed Hero Background Wallpaper + Cinematic PS5 Gradient Scrim
        heroImageView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0f
        }
        addView(heroImageView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val scrim = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#AA070A10"),
                    Color.parseColor("#33070A10"),
                    Color.parseColor("#B5070A10"),
                    Color.parseColor("#F5070A10")
                )
            )
        }
        addView(scrim, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Layer 1: Main PS5 Foreground UI
        val mainCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(14), dp(22), dp(14))
        }
        addView(mainCol, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Top Bar (Clock, PC Wi-Fi Badge, Tool Icons)
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        clockText = TextView(context).apply {
            text = timeFormat.format(Date())
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        topBar.addView(clockText)

        val pcBadge = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(5), dp(12), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#661A2233"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#44FFFFFF"))
            }
            setOnClickListener { listener?.onConnectPcClicked() }
        }
        pcStatusDot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#F5A623"))
            }
        }
        pcStatusText = TextView(context).apply {
            text = "Conectar ao PC (Wi-Fi)"
            setTextColor(Color.parseColor("#E8EEF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        pcBadge.addView(pcStatusDot, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(7) })
        pcBadge.addView(pcStatusText)
        topBar.addView(pcBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(14)
        })

        topBar.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        fun makeTopCircleBtn(label: String, desc: String, onClick: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                contentDescription = desc
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#881B2434"))
                    setStroke(dp(1), Color.parseColor("#44FFFFFF"))
                }
                setOnClickListener { onClick() }
            }
        }

        val btnLp = { LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(8) } }
        topBar.addView(makeTopCircleBtn("+", "Adicionar Jogo") { listener?.onAddGameClicked() }, btnLp())
        topBar.addView(makeTopCircleBtn("↻", "Atualizar") { listener?.onRefreshClicked() }, btnLp())
        topBar.addView(makeTopCircleBtn("🎮", "Só Controle") { listener?.onOpenControllerOnlyClicked() }, btnLp())
        topBar.addView(makeTopCircleBtn("⚙", "Ajustes") { listener?.onSettingsClicked() }, btnLp())

        mainCol.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Category Filter Row (like "ALL  RACING  ROLEPLAYING  SPORTS...")
        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        categoryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        catScroll.addView(categoryRow)
        mainCol.addView(catScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        // Middle Area (Open hero showcase + centered empty/setup prompt when needed)
        val centerArea = FrameLayout(context)
        emptyStateBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC121824"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#334466"))
            }
        }
        emptyTitleText = TextView(context).apply {
            text = "Conecte ao DualSensePCBridge.exe no PC"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        emptyDescText = TextView(context).apply {
            text = "Depois adicione os caminhos dos seus jogos (.exe), pastas ou importe direto da Steam."
            setTextColor(Color.parseColor("#B5C2D8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(12))
        }
        val emptyBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        emptyBtnRow.addView(MaterialButton(context).apply {
            text = "Conectar PC (Wi-Fi)"
            setBackgroundColor(Color.parseColor("#0078FF"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener { listener?.onConnectPcClicked() }
        })
        emptyBtnRow.addView(MaterialButton(context).apply {
            text = "+ Adicionar .exe / Pasta"
            setBackgroundColor(Color.parseColor("#107C10"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener { listener?.onAddGameClicked() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        })
        emptyBtnRow.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Importar Steam"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener { listener?.onScanSteamClicked() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        })

        emptyStateBox.addView(emptyTitleText)
        emptyStateBox.addView(emptyDescText)
        emptyStateBox.addView(emptyBtnRow)
        centerArea.addView(emptyStateBox, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        mainCol.addView(centerArea, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Lower Horizontal PS5 Game Cover Carousel
        val carouselScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
        }
        carouselContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(2), dp(4), dp(24), dp(4))
        }
        carouselScroll.addView(carouselContainer)
        mainCol.addView(carouselScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(148)))

        // Bottom Bar: Game Name Left + Action Pills Right
        bottomBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        selectedTitleText = TextView(context).apply {
            text = "Selecione um jogo"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        selectedSubtitleText = TextView(context).apply {
            text = "Toque em um card para selecionar e toque novamente para jogar"
            setTextColor(Color.parseColor("#A5B5D0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(selectedTitleText)
        titleCol.addView(selectedSubtitleText)
        bottomBar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(12)
        })

        val desktopBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Tela do PC"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setOnClickListener { listener?.onOpenDesktopStreamClicked() }
        }
        playGameBtn = MaterialButton(context).apply {
            text = "✕  JOGAR"
            setBackgroundColor(Color.WHITE)
            setTextColor(Color.parseColor("#0B101A"))
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setOnClickListener {
                val game = getSelectedGame() ?: return@setOnClickListener
                listener?.onLaunchGame(game)
            }
        }
        bottomBar.addView(desktopBtn)
        bottomBar.addView(playGameBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        })

        mainCol.addView(bottomBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        // Layer 2: Sleek Launching Overlay
        launchingOverlay = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#D8080B12"))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
        }
        val launchCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(22), dp(28), dp(22))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#161D2B"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#0078FF"))
            }
        }
        launchingText = TextView(context).apply {
            text = "Iniciando jogo no PC..."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        }
        launchCard.addView(ProgressBar(context))
        launchCard.addView(launchingText)
        launchingOverlay.addView(launchCard, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(launchingOverlay, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        renderCategoryPills()
        refreshSelectionUi()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        handler.removeCallbacks(clockRunnable)
        handler.post(clockRunnable)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(clockRunnable)
    }

    fun setConnectionInfo(ip: String?, port: Int, connectedName: String?, isConnected: Boolean) {
        this.pcIp = ip
        this.hubPort = port
        this.pcConnectedName = connectedName
        pcStatusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                when {
                    isConnected -> Color.parseColor("#2ECC71")
                    !ip.isNullOrBlank() -> Color.parseColor("#F5A623")
                    else -> Color.parseColor("#8A9BB5")
                }
            )
        }
        pcStatusText.text = when {
            !connectedName.isNullOrBlank() -> "PC: $connectedName"
            !ip.isNullOrBlank() -> "PC: $ip"
            else -> "Conectar ao PC (Wi-Fi)"
        }
        updateEmptyState()
    }

    fun setLibraryData(api: HubApiClient, ip: String, port: Int, snapshot: PcLibrarySnapshot) {
        this.apiClient = api
        this.pcIp = ip
        this.hubPort = port
        this.pcConnectedName = snapshot.pcName
        this.allGames = snapshot.games
        setConnectionInfo(ip, port, snapshot.pcName, isConnected = true)
        applyCategoryFilter()
    }

    fun showLaunchingOverlay(gameName: String) {
        launchingText.text = "Abrindo $gameName no PC..."
        launchingOverlay.visibility = View.VISIBLE
    }

    fun hideLaunchingOverlay() {
        launchingOverlay.visibility = View.GONE
    }

    private fun renderCategoryPills() {
        categoryRow.removeAllViews()
        CATEGORIES.forEach { cat ->
            val selected = cat.equals(selectedCategory, ignoreCase = true)
            val pill = TextView(context).apply {
                text = cat.uppercase(Locale.getDefault())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.SANS_SERIF, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#9BAAC4"))
                setPadding(dp(12), dp(5), dp(12), dp(5))
                background = if (selected) {
                    GradientDrawable().apply {
                        setColor(Color.parseColor("#2E4868"))
                        cornerRadius = dp(16).toFloat()
                        setStroke(dp(1), Color.parseColor("#8CC4FF"))
                    }
                } else null
                setOnClickListener {
                    selectedCategory = cat
                    renderCategoryPills()
                    applyCategoryFilter()
                }
            }
            categoryRow.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            })
        }
    }

    private fun applyCategoryFilter() {
        filteredGames = if (selectedCategory.equals("Todos", ignoreCase = true)) {
            allGames
        } else {
            allGames.filter { it.category.equals(selectedCategory, ignoreCase = true) }
        }
        if (filteredGames.isNotEmpty() && filteredGames.none { it.id == selectedGameId }) {
            selectedGameId = filteredGames.first().id
        }
        renderCarousel()
        refreshSelectionUi()
        updateEmptyState()
    }

    private fun updateEmptyState() {
        when {
            filteredGames.isNotEmpty() -> emptyStateBox.visibility = View.GONE
            pcIp.isNullOrBlank() -> {
                emptyStateBox.visibility = View.VISIBLE
                emptyTitleText.text = "Conecte ao DualSensePCBridge.exe no PC"
                emptyDescText.text = "Deixe o PC e o celular no mesmo Wi-Fi e toque em 'Conectar PC'."
            }
            else -> {
                emptyStateBox.visibility = View.VISIBLE
                emptyTitleText.text = "Nenhum jogo nesta categoria ainda"
                emptyDescText.text = "Toque em '+ Adicionar .exe / Pasta' ou 'Importar Steam' para montar seu Hub PS5."
            }
        }
    }

    private fun getSelectedGame(): PcGameItem? = filteredGames.firstOrNull { it.id == selectedGameId }

    private fun renderCarousel() {
        carouselContainer.removeAllViews()
        val ip = pcIp
        val api = apiClient

        filteredGames.forEach { game ->
            val isSelected = game.id == selectedGameId
            val tileSize = if (isSelected) dp(134) else dp(112)

            val card = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#161D2B"))
                    cornerRadius = dp(14).toFloat()
                    if (isSelected) {
                        setStroke(dp(3), Color.WHITE)
                    } else {
                        setStroke(dp(1), Color.parseColor("#33FFFFFF"))
                    }
                }
                setPadding(dp(3), dp(3), dp(3), dp(3))
            }

            val img = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.parseColor("#121722"))
            }
            card.addView(img, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

            val fallbackTitle = TextView(context).apply {
                text = game.name
                setTextColor(Color.parseColor("#D8E4F8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(6), dp(6), dp(6))
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            }
            card.addView(fallbackTitle, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

            val tag = TextView(context).apply {
                text = if (game.source == "Steam") "STEAM" else "PS5"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setPadding(dp(5), dp(2), dp(5), dp(2))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#B00D121B"))
                    cornerRadius = dp(6).toFloat()
                }
            }
            card.addView(tag, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                bottomMargin = dp(6)
                marginEnd = dp(6)
            })

            if (ip != null && api != null) {
                api.fetchImage(ip, hubPort, "/api/cover/${game.id}", "cover_${game.id}", 420) { bmp ->
                    if (bmp != null) {
                        img.setImageBitmap(bmp)
                        fallbackTitle.visibility = View.GONE
                    }
                }
            }

            card.setOnClickListener {
                if (selectedGameId == game.id) {
                    listener?.onLaunchGame(game)
                } else {
                    selectedGameId = game.id
                    renderCarousel()
                    refreshSelectionUi()
                }
            }
            card.setOnLongClickListener {
                AlertDialog.Builder(context)
                    .setTitle(game.name)
                    .setMessage("Remover '${game.name}' do Hub PS5?")
                    .setPositiveButton("Remover") { _, _ -> listener?.onDeleteGame(game) }
                    .setNegativeButton("Cancelar", null)
                    .show()
                true
            }

            val lp = LinearLayout.LayoutParams(tileSize, tileSize).apply {
                marginEnd = dp(10)
            }
            carouselContainer.addView(card, lp)
        }
    }

    private fun refreshSelectionUi() {
        val game = getSelectedGame()
        if (game == null) {
            selectedTitleText.text = if (pcIp == null) "PlayStation PC Hub" else "Nenhum jogo selecionado"
            selectedSubtitleText.text = "Use 'Tela do PC' ou adicione os executáveis dos seus jogos"
            playGameBtn.isEnabled = false
            playGameBtn.alpha = 0.45f
            heroImageView.setImageDrawable(null)
            heroImageView.alpha = 0f
            return
        }

        playGameBtn.isEnabled = true
        playGameBtn.alpha = 1f
        selectedTitleText.text = game.name
        val shortExe = game.exePath.substringAfterLast('\\').substringAfterLast('/')
        selectedSubtitleText.text = "${game.category} • ${game.source} • $shortExe"

        val ip = pcIp
        val api = apiClient
        if (ip != null && api != null) {
            api.fetchImage(ip, hubPort, "/api/hero/${game.id}", "hero_${game.id}", 1280) { bmp ->
                if (selectedGameId == game.id && bmp != null) {
                    heroImageView.animate().cancel()
                    heroImageView.setImageBitmap(bmp)
                    heroImageView.alpha = 0.35f
                    heroImageView.animate().alpha(1f).setDuration(260L).start()
                }
            }
        }
    }
}
