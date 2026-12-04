# Ponte Mobile — ZapAPI Android

Aplicativo Android nativo (Kotlin + Jetpack Compose) para acompanhar as conversas da plataforma ZapApi, sem utilizar WhatsApp Web nem inserir credenciais da Meta no celular.

## Estado

- Interface estilo mensageiro: conversas, busca, chat, campos de envio e indicadores de mensagem.
- A lista separa conversas Abertas, Não lidas, Encerradas e Arquivadas conforme os estados do painel web; um toque longo abre ações para arquivar, renomear, encerrar, marcar como não lida e fixar no topo.
- Login próprio do backend; token de sessão armazenado com Android Keystore AES-GCM.
- Cliente HTTP restrito a `https://zapapi.inf.br/mobile-api/v1/`; bloqueia qualquer host ou caminho fora do contrato antes do envio.
- Firebase Cloud Messaging recebe eventos do backend e registra/atualiza o token FCM em `POST /devices`; a rede Google do SDK é apenas transporte de push.
- O app usa autenticação móvel própria com Bearer da ZapAPI e não envia `tenant_id` nem `X-Workspace-Slug`.
- A aba Contatos usa conversas existentes; templates aprovados podem ser consultados e enviados dentro da conversa pelo backend.
- O chat envia e recebe imagens, stickers WebP, áudios, vídeos/GIFs e documentos pela API móvel autenticada; os arquivos ficam no cache privado do aplicativo.
- As telas respeitam as barras de status/navegação e o compositor do chat acompanha dinamicamente a altura do teclado.
- Não contém token Meta, App Secret ou credenciais privadas.

## Requisitos

Android Studio atualizado, Android SDK 35+, JDK 17, conexão HTTPS.

Abra a pasta no Android Studio, sincronize Gradle e execute `app`. O projeto usa AGP 8.9.2, Kotlin 2.1.20 e Compose BOM 2025.04.01, versões conservadoras para facilitar o primeiro build. Uma atualização de dependências pode ser feita após a primeira compilação.

Para habilitar Firebase: crie o app Android no Firebase com package `br.com.prodatastelecom.zapapi`, coloque o `google-services.json` em `app/`, sincronize o Gradle. A configuração é opcional para builds sem Firebase.

Veja `docs/BACKEND_CONTRACT.md` para os endpoints necessários e política de segurança.

## Backend oficial ZapApi

O único endpoint aceito é `https://zapapi.inf.br/mobile-api/v1/`. A tela de configurações permite ajustar timeouts e diagnóstico, mas não alterar host, prefixo, rotas ou tenant. Configurações antigas que apontavam para outro host são removidas e a sessão/cache associado é invalidado antes de qualquer chamada.


## Android 1.2.12 — ZapApi Messenger

O APK de teste é compilado pelo GitHub Actions e pode ser instalado internamente. O endpoint permanece fixo em `https://zapapi.inf.br/mobile-api/v1/`. Configurar o Firebase é opcional para compilar; o backend precisa de infraestrutura FCM própria para enviar pushes.

O APK gerado no CI é **debug assinado com chave de desenvolvimento**, adequado para instalação interna/teste, não para Play Store. 

O envio de mídia exige a rota móvel compatível do backend V2. Publique o backend correspondente antes de habilitar o APK em produção.
