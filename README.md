# ArkPlayer

O **ArkPlayer** é um reprodutor de áudio audiófilo de alta fidelidade (Hi-Fi) para Android. Ele foi projetado para oferecer reprodução de áudio bit-perfect, baixa latência e suporte nativo a formatos de alta resolução, integrando também serviços na nuvem e streaming.

---

## 🚀 Principais Recursos

### 🔊 Mecanismo de Áudio Nativo (JNI / C++)
O coração do ArkPlayer possui um decodificador próprio implementado em C++ através do NDK do Android e acoplado à biblioteca **FFmpeg**, garantindo processamento e decodificação otimizados de formatos complexos:
*   **Decodificação DSD Nativa (D2P):** Expansão Bit-Perfect de áudio DSD de 1-bit para 32-bit Float a 2.8MHz/5.6MHz operando diretamente na camada de áudio nativa.
*   **Filtro Passa-Baixas (LPF) Dinâmico:** Filtro Kaiser ultra-steep (β=16) para transição de decimação e eliminação de ruídos de alta frequência acima de 24kHz/30kHz/50kHz.
*   **Downmix ITU-R BS.775:** Downmix manual integrado de canais surround (ex: 5.1ch) para estéreo (2ch) operando diretamente na onda nativa a 2.8MHz.
*   **Bypass Shield:** Detecção inteligente de DACs USB externos (como dispositivos HiBy) com capacidade de bypass das limitações de processamento de áudio padrão do Android.

### 📁 Suporte Amplo a Formatos
*   **Formatos Audiófilos:** DSF, DFF (DSD64/DSD128), FLAC, AIFF, ALAC e WAV.
*   **Canais Avançados:** Suporte a decodificação de TrueHD, MLP, EAC3 e AC3.
*   **Metadados Robustos:** Extração nativa de capas de álbum e tags ID3 de arquivos locais de áudio através da biblioteca JAudioTagger.

### ☁️ Integração com Serviços
*   **Microsoft OneDrive:** Navegue, reproduza e gerencie sua biblioteca de áudio armazenada na nuvem do OneDrive com renovação automática de tokens de download via API do Microsoft Graph.
*   **Tidal Streaming:** Conecte sua conta do Tidal para pesquisar faixas, álbuns e playlists diretamente no player com streaming de áudio de alta resolução.

### 🎨 Interface Moderna (Jetpack Compose)
*   **Design Minimalista:** UI totalmente construída em Jetpack Compose com navegação por abas intuitiva.
*   **Spectrum Visualizer:** Analisador de espectro de áudio animado integrado em tempo real no player principal e na lista de reprodução, reagindo dinamicamente às frequências da música.

---

## 🛠️ Arquitetura e Estrutura do Projeto

*   `/app/src/main/cpp`: Camada de processamento nativo em C++ (decodificação de áudio, resampler e ponte JNI para o player).
*   `/app/src/main/java`:
    *   `com.arkplayer.playback`: Mecanismo e serviços de reprodução de áudio de baixa latência baseados no ExoPlayer (Media3).
    *   `com.arkplayer.auth`: Módulos de autenticação e conexões com OneDrive (AppAuth) e Tidal (OAuth Device Flow).
    *   `com.arkplayer.ui`: Telas e componentes em Jetpack Compose (Spectrum visualizer, player principal e exploradores).
*   `/app/src/main/jniLibs`: Bibliotecas compartilhadas do FFmpeg (`.so`) compiladas para a arquitetura `arm64-v8a`.

---

## ⚙️ Configuração e Build

### 1. Requisitos de Ambiente
*   Android Studio Koala ou mais recente.
*   Android SDK (API level 36).
*   Android NDK r26b.

### 2. Configurando Credenciais Locais
Por razões de segurança, as chaves de API e segredos do Tidal e OneDrive são injetadas em tempo de build a partir de um arquivo local. Crie um arquivo `local.properties` na raiz do seu projeto e adicione as seguintes propriedades:

```properties
# Caminho do SDK do Android no seu computador
sdk.dir=SEU_CAMINHO_PARA_O_SDK

# Credenciais de APIs de Terceiros
tidal.client_id="SEU_TIDAL_CLIENT_ID"
tidal.client_secret="SEU_TIDAL_CLIENT_SECRET"
onedrive.client_id="SEU_ONEDRIVE_CLIENT_ID"
```

O Gradle lerá automaticamente esse arquivo e gerará os campos no `BuildConfig` sem expor segredos no histórico de versionamento do Git.

---

## 📄 Licença

Este projeto é desenvolvido para fins acadêmicos e pessoais. Consulte as licenças de terceiros integradas para uso das dependências como FFmpeg e JAudioTagger.
