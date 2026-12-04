# Contrato da API móvel — ZapApi

**O app Android não fala com a Graph API da Meta.** Ele fala com um adaptador HTTPS próprio, autenticado e restrito ao tenant. A única origem de API aceita é `https://zapapi.inf.br/mobile-api/v1`; host, prefixo e rotas não são configuráveis. O cliente HTTP bloqueia URLs fora do contrato antes de abrir a conexão. O SDK FCM usa serviços Google para transportar push; ele não usa endpoints da Meta.

URL base da plataforma e prefixo:
```
https://zapapi.inf.br
mobile-api/v1
```
O endpoint completo fica em `https://zapapi.inf.br/mobile-api/v1/`. Uma URL legada com esse sufixo é normalizada para o mesmo endpoint durante a migração.

> O contrato é servido pelo domínio oficial da plataforma em `/mobile-api/v1/`. O app não chama o domínio legado. Leitura e envio de mídia usam a sessão Bearer e a autorização do tenant; o envio requer a rota V2 compatível abaixo.

## Autenticação

`POST auth/login` JSON `{"email":"operador@empresa.com","password":"..."}` -> 200 `{"access_token":"TOKEN_OPACO_COM_20_OU_MAIS_CARACTERES","expires_in":3600}`

- HTTPS obrigatório, senha validada por hash do servidor.
- Restringir usuários ativos e tenant ativo, controlar tentativas, emitir sessão revogável de curta duração.
- Não utilizar token da Meta, App Secret, cookie PHP ou token de API de integração externa como sessão mobile.
- Recomendação futura: refresh tokens rotativos vinculados ao dispositivo.
- Todas as rotas seguintes exigem `Authorization: Bearer <access_token>`.
- O tenant é derivado da sessão Bearer. O APK não envia `tenant_id` nem `X-Workspace-Slug`.
- `POST auth/logout` -> 200 `{"ok":true}` (revoga sessão).

## Conversas

`GET conversations` ->

```json
{"data":[{"id":"123","name":"Prodatas","phone":"5535988566222","last_message":"Oi","updated_at":"09:31","unread_count":1,"conversation_status":"open","manual_unread":false,"archived":false,"pinned":false}]}
```

Somente dados associados ao tenant da sessão. Não aceitar `tenant_id` do aplicativo. No backend atual, o `id` retornado usa `{account_id}-{phone}`. O backend deve tratar esse ID e todo `account_id` vindo do cliente como não confiáveis e validá-los contra o tenant da sessão em cada operação.

Para os filtros do APK, `conversation_status` deve refletir a mesma regra do painel (`open` ou `closed`, reabrindo visualmente quando chega uma mensagem nova), `manual_unread` deve refletir a marcação manual de não lida e `archived` deve refletir o arquivamento. Conversas arquivadas ficam somente em Arquivadas; Abertas, Não lidas e Encerradas excluem arquivadas.

`POST conversations` JSON `{"phone":"5535988566222"}` -> 200 `{"id":"123"}`

Cria ou abre uma conversa existente para o telefone dentro do tenant; **não envia mensagem automaticamente**. Validar número E.164 sem +.

`GET conversations/{account_id}-{phone}/messages` ->

```json
{"data":[
 {"id":"1","text":"Oi","direction":"inbound","created_at":"09:31","status":"received","type":"text","has_media":false,"media_mime":"","media_filename":""},
 {"id":"2","text":"Anexo recebido: audio","direction":"inbound","created_at":"09:32","status":"received","type":"audio","has_media":true,"media_mime":"audio/ogg","media_filename":""}
]}
```

Ordenar cronologicamente. Excluir campos sensíveis e não expor payloads brutos do webhook.
O endpoint não expõe o ID interno da Meta nem URLs externas. `GET media/{message_id}` retorna os bytes da mídia pela sessão móvel, após confirmar que a mensagem pertence ao tenant. Imagens, stickers, áudio e vídeo são servidos inline; documentos são servidos como anexo.

`GET media/{message_id}` -> bytes do arquivo

- Exige `Authorization: Bearer <access_token>`.
- A consulta liga a mensagem ao tenant da sessão e só aceita mensagens com anexo.
- O backend usa o proxy de mídia da dashboard, que valida o host da Meta, limita o tamanho e não expõe o token da Meta ao app.

`POST conversations/{account_id}-{phone}/media` multipart com `file` obrigatório, `type` (`image`, `audio`, `video`, `sticker` ou `document`), `caption` opcional e `gif_playback` (`true`/`false`) -> 200 `{"id":"3","status":"accepted","type":"image"}`.

- Enviar `Idempotency-Key` (UUID por tentativa); o backend deve vincular a chave ao usuário, tenant, conta, conversa e hash do conteúdo.
- `image/webp` permite escolher imagem ou sticker. GIF animado deve ser transformado pelo backend em MP4 com `gif_playback=true`; o APK envia bytes e nunca converte para URL da Meta.
- O backend valida MIME real, extensão, tipo, tamanho, consentimento, janela de 24 h e vínculo tenant–conta–conversa antes de chamar a Meta.
- A resposta contém o ID local numérico da mensagem, que o APK usa para sincronizar estado via webhook/polling.

`POST conversations/{account_id}-{phone}/messages` JSON `{"text":"Olá!"}` -> 200/202 `{"id":"3","status":"queued"}`

- **Backend** valida consentimento e janela real de atendimento de 24 horas. Mensagens de teste jamais abrem janela.
- Para conversas fora da janela, responder **409** com `{"error":"É necessário usar um template aprovado."}`, sem enviar texto livre.
- Conectar ao mecanismo de envio do ZapApi, sem duplicar a implementação da Cloud API.
- Usar fila/idempotência e persistir status real obtido por webhooks da Meta.
- Validar permissões do operador na conversa.

## Rotas usadas pelo APK

| Fluxo | Rota do backend | Frequência |
|---|---|---|
| Login | `POST /mobile-api/v1/auth/login` | Ao autenticar; recebe sessão ZapAPI Bearer |
| Conversas | `GET /mobile-api/v1/conversations` | Atualização em primeiro plano a cada 1 s |
| Conta/número | `account_id` e `account_name` vêm em `GET /mobile-api/v1/conversations`; o APK não chama `GET /accounts` | O ID composto retornado é usado nas rotas da conversa; criação nova usa `POST /conversations` com `phone` |
| Página de mensagens | `GET /mobile-api/v1/conversations/{account_id}-{phone}/messages?limit=10` | Abrir chat ou buscar a página anterior ao chegar ao topo |
| Mensagens/status novos | `GET /mobile-api/v1/conversations/{account_id}-{phone}/messages?after_id=…&ids=…` | A cada 1 s enquanto o chat está aberto; consulta o backend, não a Meta |
| Confirmação de leitura | `POST /mobile-api/v1/conversations/{account_id}-{phone}/read` | Ao abrir/ler mensagens |
| Envio de texto | `POST /mobile-api/v1/conversations/{account_id}-{phone}/messages` | Ação do operador |
| Lista de templates | `GET /mobile-api/v1/templates?account_id=…` | Ao abrir o seletor; sem polling. O backend valida a conta no tenant da sessão e consulta templates na Meta |
| Envio de template | `POST /mobile-api/v1/conversations/{account_id}-{phone}/templates` | Ação do operador; backend revalida template, consentimento e janela |
| Mídia | `GET /mobile-api/v1/media/{message_id}` | Download sob demanda quando aparece na tela; bytes vão para cache privado. Nenhuma URL assinada da Meta é recebida pelo APK |
| Envio de mídia | `POST /mobile-api/v1/conversations/{account_id}-{phone}/media` | Multipart (`file`, `type`, `caption`, `gif_playback`) e `Idempotency-Key`; envio Graph apenas no backend |
| Foto do contato | `GET /mobile-api/v1/contacts/{account_id}-{phone}/photo` | Sob demanda, com cache por versão |
| Token FCM do dispositivo | `POST /mobile-api/v1/devices` | Depois do login ou da renovação do token FCM |
| Logout | `POST /mobile-api/v1/auth/logout` | Ação do operador; revoga sessão e dispositivo |

O polling é frequente (60 chamadas/minuto por tela ativa), mas as rotas de conversas e mensagens no backend consultado leem o banco local. Templates são consultados somente quando o operador abre o seletor; mídia e fotos são solicitadas sob demanda e ficam em cache. O APK não faz polling da Meta. O intervalo atual permanece em 1 s para preservar a latência de atualização definida para o app.

Limitação de fluxo: ao criar uma conversa, o APK envia apenas `phone`. O backend seleciona automaticamente o único número ativo do tenant e retorna erro se houver vários; o APK ainda não oferece seletor de número para essa operação.

## Firebase (preparado)

`POST devices` JSON `{"platform":"android","fcm_token":"..."}` -> 200 `{"ok":true}`

- Autenticação obrigatória. Associar o FCM token à sessão, usuário, tenant e dispositivo.
- Substituir token em `onNewToken`, revogar ao deslogar.
- Enviar push pelo **Firebase Admin SDK/FCM HTTP v1 no backend**, nunca do APK.
- O FCM é um evento de dados enviado pelo backend (`type`, `conversation_id`, `message_id`; o backend atual também envia `sender` e `preview` para a notificação). O APK valida o tipo/IDs e exibe o evento; não se conecta à Meta para processá-lo.
- Proteção contra recebimento de notificações de outros tenants e desduplicação de eventos.

## Testes de aceitação

1. Login correto e inválido, bloqueio por excesso de tentativas, expiração e revogação.
2. Duas empresas distintas não veem as conversas uma da outra.
3. Listagem recebe o contato real criado pelo webhook Meta.
4. Envio dentro da janela aparece em WhatsApp e chega a `read`.
5. Envio fora da janela devolve 409.
6. Instalação sem `google-services.json` não exige Firebase; quando habilitado, token é registrado após login.
7. Push só é entregue ao tenant correto, e logout remove autorização.
8. API responde com JSON também para erros; não redireciona para login HTML.
9. Imagens, stickers, áudios, vídeos e documentos só podem ser baixados por sessão válida do tenant proprietário.
10. Uploads autorizados chegam ao contato uma vez; replay idempotente não duplica e conta/conversa de outro tenant não alcança a Graph API.

## Integrações ainda planejadas

- Respostas rápidas, arquivos, fotos, áudios, atribuição de atendentes e presença.

O desenho visual foi criado para parecer familiar a mensageiros, mas o app é **Ponte**, não o cliente oficial do WhatsApp.

## Cache local e sincronizacao incremental

- `GET conversations/{account_id}-{phone}/messages?limit=10` retorna no maximo as 10 mensagens mais recentes carregadas, em ordem cronologica, com `has_more`.
- `before_id` busca a proxima pagina antiga, limitada a 10 mensagens. O APK só persiste essa página depois que é carregada ao chegar ao topo da lista.
- `after_id` sincroniza mensagens novas. `ids` pede somente a atualizacao de status das mensagens que ja estao carregadas e das mensagens pendentes de confirmacao.
- O APK usa SQLite privado, separado pela sessão autenticada, e limpa o cache ao sair, trocar de conta ou detectar alteração de servidor.
