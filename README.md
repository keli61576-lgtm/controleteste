# DualSense Virtual Controller + Streaming do PC no Celular (Android + Windows)

Transforme seu celular Android em um **controle PS5 DualSense completo** para jogar na **Steam**, agora com **Streaming da Tela + Áudio dos Jogos do PC em 60 FPS via Wi-Fi (NVIDIA NVENC)** diretamente atrás dos botões transparentes no celular — mantendo vibração tátil PS5, vibração dos jogos, giroscópio, temas e editor de layout.

---

## O que tem neste projeto

1. **`android-app/` (APK Android)**
   - **Novo Modo Wi-Fi (Tela + Áudio + Controle no Celular):**
     - Decodificação **H.264 por hardware (`MediaCodec` baixa latência)** exibindo a tela do seu PC em tempo real no fundo da tela do celular.
     - **Áudio estéreo 48 kHz** dos jogos transmitido junto via UDP de baixa latência.
     - **Overlay transparente customizável** (`15%` a `100%` de opacidade nos Ajustes) para enxergar o jogo nitidamente com os botões DualSense flutuando por cima.
   - Controle completo DualSense com 6 temas, editor interativo (arrastar/redimensionar qualquer grupo de botões), remapeamento livre, giroscópio, gatilhos analógicos `L2/R2`, barra Lightbar RGB e vibração tátil/rumble.
   - Mantém **Bluetooth** como opção secundária (PC Bridge ou Bluetooth HID Direto).

2. **`pc-bridge/` (Programa para Windows `DualSensePCBridge.exe` + `ffmpeg.exe`)**
   - Emula controle **PlayStation DualShock 4** (ou **Xbox 360**) no Windows via **ViGEmBus** com Lightbar RGB e vibração.
   - Captura a tela via **DXGI Desktop Duplication (`ddagrab`)** e codifica via **NVIDIA NVENC H.264** (`-tune ull -zerolatency 1 -bf 0`) sem pesar no jogo (com fallback automático para Windows GPU MediaFoundation / CPU x264).
   - Captura o **áudio do Windows via WASAPI Loopback** e envia em pacotes de 5 ms junto ao controle.

---

## Como baixar os arquivos prontos

1. Acesse a aba **Actions** do repositório: https://github.com/keli61576-lgtm/controleteste/actions
2. Abra o build verde mais recente e baixe os 2 artefatos em **Artifacts**:
   - **`DualSenseController-Android-APK`** → `DualSenseVirtualController.apk` (instale no celular).
   - **`DualSensePCBridge-Windows-EXE`** → extraia o ZIP para uma pasta (ele já vem com **`DualSensePCBridge.exe`** e **`ffmpeg.exe`** juntos!).

---

## Como jogar vendo a tela e ouvindo o som do PC no Celular (Wi-Fi)

1. No Windows, mantenha o **ViGEmBus** instalado (https://github.com/nefarius/ViGEmBus/releases/latest) e extraia `DualSensePCBridge.exe` + `ffmpeg.exe` na **mesma pasta**.
2. Abra o **`DualSensePCBridge.exe`** no PC (se o **Firewall do Windows** pedir permissão de rede, marque **Redes Privadas** e clique em **Permitir acesso**).
   - No quadro verde de Streaming, você pode escolher **720p 60 FPS** ou **1080p 60 FPS**, taxa de bits (**16 Mbps** a **35 Mbps**) e manter **Auto (NVIDIA NVENC)** + **Apagar tela do PC** / **Mutar som do PC** ativados *(pressione **`Ctrl + Alt + F12`** a qualquer momento para restaurar a tela do PC)*.
3. Deixe o **celular e o PC na mesma rede Wi-Fi** (de preferência **Wi-Fi 5 GHz** para menor latência).
4. Abra o **`DualSense Virtual`** no celular, toque no ícone de conexão no topo do touchpad e clique no seu PC encontrado automaticamente (ou digite o **IP** mostrado na janela do `DualSensePCBridge.exe`).
5. Pronto! O jogo aparece em tela cheia no celular com som, vibração e botões transparentes.
   - *(Para deixar os botões mais claros ou escuros durante o jogo, toque na **engrenagem de Ajustes → Streaming da Tela do PC → Transparência dos Botões no Jogo**.)*
