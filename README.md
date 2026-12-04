# DualSense Virtual Controller para Steam (Android + Windows)

Transforme seu celular Android em um **controle PS5 DualSense completo** para jogar na **Steam**, funcionando **somente na horizontal (celular deitado)**, via **Bluetooth**, com **analógicos e botões suaves**, **vibração tátil estilo PS5** e **vibração real dos jogos**.

---

## O que tem neste projeto

1. **`android-app/` (APK Android)**
   - Visual fiel ao **PS5 DualSense Branco e Preto** com Touchpad, barra luminosa **RGB Lightbar** lateral, D-Pad e botões `△ ○ ✕ □` cristalinos, `L1/R1`, gatilhos analógicos `L2/R2`, botões `Create`, `Options`, `PS`, `Mic Mute` e dois analógicos côncavos simétricos.
   - Trava automática em modo paisagem (`sensorLandscape` — celular deitado) em tela cheia.
   - Multi-toque de 10 dedos (mova os 2 analógicos, mire com L2 e atire com R2 ao mesmo tempo).
   - Analógicos suaves com curva de resposta configurável e zona morta ajustável.
   - **Vibração tátil PS5** (feedback tátil nos botões, batente de gatilho adaptável simulado em L2/R2 e vibração real enviada pelos jogos).
   - **2 modos Bluetooth:**
     - **Modo Steam PlayStation (Recomendado):** conecta ao `DualSensePCBridge.exe` no Windows para a Steam reconhecer como controle PlayStation real, com botões `△ ○ ✕ □`, barra RGB dinâmica e vibração dupla dos jogos.
     - **Modo Bluetooth HID Direto:** conecta direto ao Bluetooth do Windows sem precisar instalar nada no PC.

2. **`pc-bridge/` (Programa para Windows `DualSensePCBridge.exe`)**
   - Recebe os comandos do celular via Bluetooth e cria um controle virtual **PlayStation DualShock 4** (ou **Xbox 360**) no Windows usando o driver open-source **ViGEmBus**.
   - Envia de volta ao celular a **vibração forte/fina** e a **cor RGB da barra Lightbar** geradas pelos jogos da Steam.

3. **`.github/workflows/build.yml` (Compilação Automática no GitHub)**
   - Compila automaticamente o **APK Android** e o **`DualSensePCBridge.exe`** na nuvem do GitHub sem precisar instalar Android Studio nem .NET no seu PC.

---

## Passo 1 — Compilar o APK e o Programa do PC pelo GitHub

1. Crie um repositório novo no seu GitHub (ex.: `dualsense-virtual-controller`).
2. Envie esta pasta para o GitHub:
   ```powershell
   git add .
   git commit -m "DualSense Virtual Controller"
   git branch -M main
   git remote add origin https://github.com/SEU_USUARIO/dualsense-virtual-controller.git
   git push -u origin main
   ```
3. No GitHub, abra a aba **Actions** do seu repositório.
4. Clique na execução mais recente (**Build DualSense Virtual Controller**).
5. Quando terminar (ícone verde), role até **Artifacts** e baixe:
   - **`DualSenseController-Android-APK`** → contém o arquivo `DualSenseVirtualController.apk` (instale no seu celular Android).
   - **`DualSensePCBridge-Windows-EXE`** → contém o arquivo `DualSensePCBridge.exe` (execute no seu PC).

---

## Passo 2 — Como Jogar na Steam (Modo Steam PlayStation — Recomendado)

1. **Instale o driver virtual open-source ViGEmBus no Windows (apenas 1 vez):**
   - Baixe o instalador oficial no GitHub: https://github.com/nefarius/ViGEmBus/releases/latest (`ViGEmBus_1.22.0_x64_x86_arm64.exe`).
   - Execute e conclua a instalação (ou clique no botão **"Baixar Driver ViGEmBus (GitHub)"** dentro do próprio `DualSensePCBridge.exe`).
2. **Pareie o celular com o Windows via Bluetooth:**
   - Ative o Bluetooth no PC e no celular, e faça o pareamento normal entre os dois dispositivos.
3. **Abra o `DualSensePCBridge.exe` no PC:**
   - Verifique se aparece **ViGEmBus OK** e **Bluetooth ativo. Aguardando conexão do celular...**.
4. **Conecte pelo celular:**
   - Abra o app **DualSense Virtual** (ele abrirá automaticamente com o celular deitado).
   - Toque no ícone de **Bluetooth** na parte superior do touchpad.
   - Selecione **Modo Steam PlayStation (Recomendado)**, escolha o seu PC na lista e toque em **Conectar**.
5. **Verifique na Steam:**
   - Abra a Steam → **Configurações** → **Controle**.
   - A Steam reconhecerá imediatamente o **"Controle do PlayStation 4"**! Ative **"Ativar a Entrada Steam para controles do PlayStation"** se desejar remapear qualquer jogo.

---

## Alternativa: Modo Bluetooth HID Direto (Sem programa no PC)

Se quiser testar rápido sem instalar o ViGEmBus nem abrir o `DualSensePCBridge.exe`:
1. Pareie o celular com o Windows.
2. No app do celular, toque no ícone de **Bluetooth**, escolha **Modo Bluetooth HID Direto** e conecte ao seu PC.
3. Na Steam, vá em **Configurações → Controle** e ative **"Ativar a Entrada Steam para controles genéricos"**.
*(Obs.: nesse modo, alguns jogos de Windows podem não enviar vibração nativa; para vibração completa e prompts de PlayStation na Steam, use o Modo Steam PlayStation com o PC Bridge.)*
