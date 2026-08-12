# Ark_Player

## Política de Privacidade

A sua privacidade é extremamente importante para nós. Esta Política de Privacidade descreve como o aplicativo ArkPlayer coleta, usa, armazena e compartilha suas informações ao utilizar nossos serviços de reprodução de áudio local e integrações com serviços de nuvem.

---

### 1. Coleta e Uso de Informações
O ArkPlayer foi desenvolvido para ser um player de áudio de alta fidelidade focado no controle local do usuário. Nós não coletamos, vendemos ou rastreamos suas informações pessoais para fins comerciais ou publicitários. As interações de dados ocorrem estritamente para habilitar as funções do aplicativo, conforme detalhado abaixo:

#### A. Arquivos de Áudio e Mídia Local

- **O que coletamos:** O aplicativo acessa os arquivos de áudio armazenados no seu dispositivo (como DSF, DFF, FLAC, WAV, entre outros) e seus metadados (capas de álbum, tags ID3, nome do artista e título da faixa).
- **Finalidade:** Permitir a indexação, organização e reprodução Bit-Perfect da sua biblioteca musical local. Esses arquivos permanecem estritamente no seu dispositivo e não são enviados para nossos servidores.

#### B. Integração com Serviços de Nuvem (Microsoft OneDrive e Google Drive)

- **O que coletamos:** Ao conectar sua conta do Microsoft OneDrive ou do Google Drive por meio de protocolos seguros de autenticação (OAuth 2.0 / AppAuth), o aplicativo solicita autorização de acesso apenas para ler e reproduzir seus arquivos de áudio armazenados na nuvem (usando o escopo `drive.readonly` no Google Drive e permissões de leitura no OneDrive).
- **Finalidade:** Navegar, reproduzir e gerenciar sua biblioteca musical armazenada no OneDrive e no Google Drive através das APIs oficiais do Microsoft Graph e do Google Drive.
- **Tratamento de Credenciais:** Suas credenciais de login (e-mail e senha) são inseridas diretamente na interface segura da Microsoft ou do Google. O ArkPlayer não tem acesso a esses dados. Nós apenas recebemos e armazenamos localmente, de forma criptografada e segura (`EncryptedSharedPreferences`), os tokens de acesso necessários para autenticar e obter os arquivos de áudio na nuvem.

#### C. Conexões de Hardware (USB DAC)

- **O que coletamos:** O aplicativo interage com as propriedades de hardware de saída de áudio e dispositivos USB de áudio externos conectados (como conversores DAC externos).
- **Finalidade:** Otimizar e aplicar o processamento de áudio nativo (Bypass Shield e decodificação nativa DSD) diretamente para saídas USB de alto desempenho.

---

### 2. Permissões Requeridas no Sistema Android
Para funcionar corretamente, o ArkPlayer solicita o acesso a permissões específicas do sistema. Explicamos o uso de cada uma delas abaixo:

- **Acesso ao Armazenamento (`READ_EXTERNAL_STORAGE` / `READ_MEDIA_AUDIO`):** Necessária para encontrar e reproduzir os arquivos de música salvos no seu aparelho.
- **Acesso à Internet (`INTERNET`):** Necessária exclusivamente para conectar e buscar músicas nos serviços autorizados de nuvem (OneDrive e Google Drive), além de renovar tokens de autenticação.
- **Serviços em Primeiro Plano (`FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK`):** Necessária para manter a reprodução da música de forma contínua em segundo plano enquanto você utiliza outros aplicativos ou com a tela apagada.
- **Evitar Modo de Suspensão (`WAKE_LOCK`):** Necessária para garantir que o processador nativo de áudio não seja interrompido pelo sistema durante a audição.
- **Modificar Configurações de Áudio (`MODIFY_AUDIO_SETTINGS`):** Necessária para aplicar ajustes de equalização, filtros LPF e downmix de canais na nossa engine nativa de áudio.
- **Permissão USB (`USB_PERMISSION`):** Solicitada opcionalmente ao conectar um DAC USB externo para garantir o envio direto do fluxo de áudio sem interferência do sistema operacional.

---

### 3. Compartilhamento de Dados com Terceiros
Nós não compartilhamos seus dados com terceiros, exceto quando expressamente autorizado por você ao conectar os serviços integrados:

- **Microsoft (OneDrive):** O aplicativo realiza requisições diretas e seguras para a API da Microsoft para consultar os arquivos de áudio da sua conta. Consulte a [Política de Privacidade da Microsoft](https://privacy.microsoft.com/) para saber como eles tratam seus dados.
- **Google (Google Drive):** O aplicativo realiza requisições diretas e seguras para a API do Google Drive para consultar e transmitir os arquivos de áudio da sua conta. Consulte a [Política de Privacidade do Google](https://policies.google.com/privacy) para saber como eles tratam seus dados.

---

### 4. Segurança e Retenção dos Dados

- **Dados Locais:** Todos os tokens de acesso e preferências do usuário são gravados em armazenamento protegido do Android (`EncryptedSharedPreferences`) e são apagados automaticamente quando o aplicativo é desinstalado ou ao realizar logout.
- **Sem Servidores Próprios:** Por não utilizarmos servidores proprietários para coletar seus dados ou seu histórico de reprodução, não mantemos armazenamento persistente das suas informações fora do seu próprio dispositivo móvel.

---

### 5. Seus Direitos (LGPD / Regulamentos Gerais)
Você tem controle total sobre os dados associados ao ArkPlayer:

- Você pode desconectar suas contas do OneDrive ou do Google Drive a qualquer momento através das telas de configurações do aplicativo.
- Você pode revogar o acesso do ArkPlayer diretamente na sua página de gerenciamento de conta Microsoft ou de segurança da conta Google.
- Para remover todas as preferências e tokens locais do seu dispositivo, basta limpar os dados do aplicativo nas configurações do Android ou desinstalá-lo.

---

### 6. Alterações a Esta Política de Privacidade
Podemos atualizar nossa Política de Privacidade periodicamente. Recomendamos que você revise esta página de tempos em tempos para verificar quaisquer alterações. As modificações entram em vigor imediatamente após a publicação.

---

### 7. Contato
Se você tiver dúvidas ou sugestões sobre a nossa Política de Privacidade, não hesite em entrar em contato conosco pelo e-mail:

**E-mail de contato:** Adrianbp140@gmail.com
