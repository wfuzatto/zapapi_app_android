package br.com.prodatastelecom.zapapi

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import java.io.File
import java.time.LocalTime
import java.util.Locale
import java.util.UUID

private val Green = Color(0xFF087F68)
private val LightGreen = Color(0xFFE7F6EE)
private val ChatBackground = Color(0xFFF5F6F2)
private val Ink = Color(0xFF132722)
private const val CONVERSATION_PAGE_SIZE = 20

class MainActivity : ComponentActivity() {
    private var notificationIntent by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationIntent = intent.takeIf { it.hasExtra("conversation_id") }
        // Android 15 draws edge-to-edge for targetSdk 35. Keep content inside
        // the system bars and let Compose handle the IME insets per screen.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        val session = SecureSession(this)
        val configs = ServerConfigStore(this)
        val migratedToOfficialServer = configs.migrateToOfficialServer()
        if (migratedToOfficialServer) session.clear()
        val api = PonteApi(session, configs)
        if (migratedToOfficialServer) api.clearMessageCache()
        val activityLifecycle = lifecycle
        setContent {
            val scope = rememberCoroutineScope()
            var isLoggedIn by remember { mutableStateOf(session.read() != null) }
            var activeChat by remember { mutableStateOf<ChatSummary?>(null) }
            var selectedConversationFilter by rememberSaveable { mutableStateOf(ConversationFilter.OPEN) }
            var refreshKey by remember { mutableIntStateOf(0) }
            val pendingNotificationIntent = notificationIntent
            LaunchedEffect(pendingNotificationIntent, isLoggedIn) {
                if (!isLoggedIn || pendingNotificationIntent == null) return@LaunchedEffect
                activeChat = chatFromNotification(pendingNotificationIntent)
                notificationIntent = null
            }
            val notificationPermission = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            LaunchedEffect(isLoggedIn) {
                if (isLoggedIn && Build.VERSION.SDK_INT >= 33) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (isLoggedIn && FirebaseApp.getApps(this@MainActivity).isNotEmpty()) {
                    FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                        scope.launch { try { api.registerDevice(token) } catch (_: Exception) {} }
                    }
                }
            }
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Green, onPrimary = Color.White, background = Color.White, surface = Color.White
            )) {
                Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = Color.White) {
                    if (!isLoggedIn) {
                        LoginScreen(api, session, onLogin = { isLoggedIn = true })
                    } else if (activeChat != null) {
                        val chat = activeChat!!
                        ChatScreen(chat, api, activityLifecycle, onBack = { activeChat = null }, onUnauthorized = {
                            session.clearToken()
                            isLoggedIn = false
                            activeChat = null
                        })
                    } else {
                        HomeScreen(api, refreshKey, activityLifecycle,
                            conversationFilter = selectedConversationFilter,
                            onConversationFilterChange = { selectedConversationFilter = it },
                            onChat = { activeChat = it },
                            onRefresh = { refreshKey++ },
                            onLogout = {
                                scope.launch {
                                    try { api.logout() } catch (_: Exception) { session.clear() }
                                    api.clearMessageCache()
                                    isLoggedIn = false
                                }
                            }, onUnauthorized = {
                                session.clearToken()
                                isLoggedIn = false
                            })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra("conversation_id")) notificationIntent = intent
    }

    private fun chatFromNotification(intent: Intent): ChatSummary? {
        val id = intent.getStringExtra("conversation_id")?.trim().orEmpty()
        if (!Regex("^[1-9][0-9]{0,19}-[0-9]{7,20}$").matches(id)) return null
        val phone = id.substringAfter('-')
        val name = intent.getStringExtra("conversation_sender")?.trim()
            ?.takeIf { it.isNotBlank() && it != "ZapApi" } ?: phone
        val preview = intent.getStringExtra("conversation_preview")?.trim().orEmpty()
        // Até a API confirmar a janela, mantenha o envio livre fechado. O ChatScreen
        // atualiza este estado logo após carregar as mensagens da conversa.
        return ChatSummary(id, name, phone, preview, "", unread = 0, windowOpen = false)
    }
}

@Composable
private fun LoginScreen(api: PonteApi, session: SecureSession, onLogin: () -> Unit) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().background(Color(0xFFF7FAF8))) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(68.dp).clip(RoundedCornerShape(18.dp)).background(Green), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Forum, contentDescription = "ZapApi", tint = Color.White, modifier = Modifier.size(42.dp))
        }
        Spacer(Modifier.height(22.dp))
        Text("ZapApi Messenger", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Ink)
        Text("Suas conversas comerciais em qualquer lugar", color = Color.Gray)
        Spacer(Modifier.height(30.dp))
        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("E-mail") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Senha") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true,
            modifier = Modifier.fillMaxWidth())
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Text(error!!, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(22.dp))
        Button(onClick = {
            busy = true
            error = null
            scope.launch {
                try {
                    val authenticated = api.login(email.trim(), password)
                    session.save(authenticated.accessToken, authenticated.cacheScope)
                    onLogin()
                } catch (e: Exception) { error = e.message ?: "Não foi possível conectar." }
                finally { busy = false }
            }
        }, enabled = !busy && email.isNotBlank() && password.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp)) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White)
            else Text("Entrar")
        }
        Spacer(Modifier.height(15.dp))
        Text("Entre com sua conta ZapApi. O token da Meta permanece protegido no servidor.",
            fontSize = 12.sp, color = Color.Gray)
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun HomeScreen(api: PonteApi, refreshKey: Int, lifecycle: Lifecycle,
                       conversationFilter: ConversationFilter,
                       onConversationFilterChange: (ConversationFilter) -> Unit,
                       onChat: (ChatSummary) -> Unit,
                       onRefresh: () -> Unit,
                       onLogout: () -> Unit, onUnauthorized: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var chats by remember { mutableStateOf<List<ChatSummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var hasMoreConversations by remember { mutableStateOf(false) }
    var nextConversationCursor by remember { mutableStateOf<String?>(null) }
    var loadingMoreConversations by remember { mutableStateOf(false) }
    var loadedAdditionalPage by remember { mutableStateOf(false) }
    var newChat by remember { mutableStateOf(false) }
    var newPhone by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var contextChat by remember { mutableStateOf<ChatSummary?>(null) }
    var renameChat by remember { mutableStateOf<ChatSummary?>(null) }
    var renameValue by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(refreshKey, lifecycle, conversationFilter, search) {
        error = null
        hasMoreConversations = false
        nextConversationCursor = null
        loadingMoreConversations = false
        loadedAdditionalPage = false
        try {
            val cachedChats = if (search.isBlank())
                api.cachedConversations(conversationFilter.apiStatus, CONVERSATION_PAGE_SIZE)
            else emptyList()
            chats = cachedChats
            loading = cachedChats.isEmpty()
        } catch (_: Exception) { }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                try {
                    val page = api.conversationPage(
                        status = conversationFilter.apiStatus,
                        limit = CONVERSATION_PAGE_SIZE,
                        query = search
                    )
                    PonteMessagingService.reconcileReadCursors(context, page.conversations)
                    val oldCursor = nextConversationCursor
                    val retainedOlder = if (search.isBlank() && loadedAdditionalPage)
                        chats.drop(CONVERSATION_PAGE_SIZE) else emptyList()
                    val refreshedChats = (page.conversations + retainedOlder).distinctBy { it.id }
                    if (refreshedChats != chats) chats = refreshedChats
                    if (!loadedAdditionalPage) nextConversationCursor = page.nextCursor
                    hasMoreConversations = if (loadedAdditionalPage) !oldCursor.isNullOrBlank()
                        else page.hasMore && !page.nextCursor.isNullOrBlank()
                    if (search.isBlank()) {
                        api.cacheLoadedConversations(conversationFilter.apiStatus, refreshedChats, refreshedChats.size)
                    }
                    error = null
                } catch (e: ApiException) {
                    if (e.httpStatus == 401) { onUnauthorized(); return@repeatOnLifecycle }
                    error = e.message
                } catch (e: Exception) { error = e.message }
                loading = false
                delay(1000)
            }
        }
    }
    val currentChats by rememberUpdatedState(chats)
    val currentHasMore by rememberUpdatedState(hasMoreConversations)
    val currentCursor by rememberUpdatedState(nextConversationCursor)
    val currentLoadingMore by rememberUpdatedState(loadingMoreConversations)
    LaunchedEffect(listState, search, conversationFilter) {
        snapshotFlow {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible >= (listState.layoutInfo.totalItemsCount - 5).coerceAtLeast(0)
        }.distinctUntilChanged().collect { nearEnd ->
            val cursor = currentCursor
            if (nearEnd && currentHasMore && !currentLoadingMore && !cursor.isNullOrBlank()) {
                loadingMoreConversations = true
                try {
                    val page = api.conversationPage(
                        status = conversationFilter.apiStatus,
                        limit = CONVERSATION_PAGE_SIZE,
                        cursor = cursor,
                        query = search
                    )
                    if (page.conversations.isNotEmpty()) {
                        chats = (currentChats + page.conversations).distinctBy { it.id }
                        loadedAdditionalPage = true
                    }
                    nextConversationCursor = page.nextCursor
                    hasMoreConversations = page.hasMore && !page.nextCursor.isNullOrBlank()
                    if (search.isBlank()) {
                        val loadedChats = (currentChats + page.conversations).distinctBy { it.id }
                        api.cacheLoadedConversations(conversationFilter.apiStatus, loadedChats, loadedChats.size)
                    }
                } catch (e: ApiException) {
                    if (e.httpStatus == 401) onUnauthorized()
                    else error = e.message
                } catch (e: Exception) {
                    error = e.message
                } finally {
                    loadingMoreConversations = false
                }
            }
        }
    }
    Scaffold(topBar = {
        Column {
            Row(Modifier.fillMaxWidth().background(Color(0xFF053D30)).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("ZapApi", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 27.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Atualizar", tint=Color.White) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Mais opções", tint=Color.White) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Sair da conta") }, onClick = { menu = false; onLogout() })
                    }
                }
            }
            OutlinedTextField(value = search, onValueChange = { search = it }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("Pesquisar conversas") },
                shape = RoundedCornerShape(30.dp), modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 14.dp).padding(top = 8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConversationFilter.entries.forEach { filter ->
                    FilterChip(selected = conversationFilter == filter,
                        onClick = { onConversationFilterChange(filter) }, label = { Text(filter.label) })
                }
            }
            HorizontalDivider(color = Color(0xFFF0F1EF))
        }
    }, floatingActionButton = {
        if(tab==0) FloatingActionButton(onClick={newChat=true},
            containerColor=Green,contentColor=Color.White) {
            Icon(Icons.Default.AddComment,"Iniciar conversa")
        }
    }, bottomBar = {
        NavigationBar(containerColor=Color(0xFFF6FAF7)) {
            val titles=listOf("Conversas","Contatos","Templates","Mais")
            val icons=listOf(Icons.AutoMirrored.Filled.Chat,Icons.Default.People,
                Icons.Default.Description,Icons.Default.Apps)
            titles.forEachIndexed { index,title ->
                NavigationBarItem(selected=tab==index,onClick={tab=index},
                    icon={Icon(icons[index],contentDescription=title)},
                    label={Text(title,fontSize=10.sp)},alwaysShowLabel=true)
            }
        }
    }) { padding ->
        if(tab!=0) {
            Box(Modifier.padding(padding).fillMaxSize()){
                ZapExtras(tab,api,onChat)
            }
        } else Column(Modifier.padding(padding).fillMaxSize()) {
            if (error != null) {
                Text("Não foi possível atualizar: $error", color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp))
                TextButton(onClick = onRefresh) { Text("Tentar novamente") }
            }
            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                val shown = chats.filter {
                    (it.name.contains(search, ignoreCase = true) || it.phone.contains(search))
                }
                if (shown.isEmpty() && error == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Forum, null, tint = Green, modifier = Modifier.size(44.dp))
                            Spacer(Modifier.height(12.dp))
                            Text("Nenhuma conversa encontrada", fontWeight = FontWeight.Medium)
                            Text("As mensagens recebidas pela Meta aparecerão aqui.", color = Color.Gray, fontSize = 13.sp)
                        }
                    }
                } else {
                    LazyColumn(state = listState) {
                        items(shown, key = { it.id }) { chat ->
                            Box {
                                Row(Modifier.fillMaxWidth().combinedClickable(
                                    onClick = { onChat(chat) },
                                    onLongClick = { contextChat = chat }
                                ).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Avatar(chat.name, chat, api)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(chat.name, fontWeight = FontWeight.SemiBold, color = Ink,
                                                maxLines = 1, modifier = Modifier.weight(1f))
                                            Text(formatMessageTime(chat.time), color = Color.Gray, fontSize = 11.sp)
                                        }
                                        Spacer(Modifier.height(3.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(chat.preview, color = Color.Gray, maxLines = 1,
                                                overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                                                modifier = Modifier.weight(1f))
                                            if (chat.hasUnread) {
                                                Spacer(Modifier.width(7.dp))
                                                Badge(containerColor = Green) {
                                                    Text(chat.unread.takeIf { it > 0 }?.toString() ?: "1")
                                                }
                                            }
                                        }
                                    }
                                }
                                DropdownMenu(expanded = contextChat?.id == chat.id,
                                    onDismissRequest = { contextChat = null }) {
                                    DropdownMenuItem(text = { Text(if (chat.archived) "Desarquivar" else "Arquivar") },
                                        onClick = {
                                            contextChat = null
                                            scope.launch {
                                                try { api.updateConversation(chat.id, if (chat.archived) "unarchive" else "archive"); onRefresh() }
                                                catch (e: Exception) { error = e.message }
                                            }
                                        })
                                    DropdownMenuItem(text = { Text("Renomear") }, onClick = {
                                        contextChat = null
                                        renameValue = chat.name
                                        renameChat = chat
                                    })
                                    DropdownMenuItem(text = { Text("Marcar como não lida") }, onClick = {
                                        contextChat = null
                                        scope.launch {
                                            try { api.updateConversation(chat.id, "unread"); onRefresh() }
                                            catch (e: Exception) { error = e.message }
                                        }
                                    })
                                    DropdownMenuItem(text = { Text(if (chat.pinned) "Desafixar do topo" else "Fixar no topo") },
                                        onClick = {
                                            contextChat = null
                                            scope.launch {
                                                try { api.updateConversation(chat.id, if (chat.pinned) "unpin" else "pin"); onRefresh() }
                                                catch (e: Exception) { error = e.message }
                                            }
                                        })
                                }
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = Color(0xFFEDEDEC))
                        }
                        if (loadingMoreConversations) {
                            item(key = "conversation-page-loading") {
                                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    if (newChat) {
        AlertDialog(onDismissRequest = { newChat = false },
            title = { Text("Iniciar conversa") },
            text = {
                Column {
                    Text("Informe o número com código do país, sem + ou espaços.", fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(value = newPhone, onValueChange = { newPhone = it.filter(Char::isDigit) },
                        label = { Text("Telefone (ex.: 5535999999999)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                    Text("Fora da janela de 24 horas, o backend exigirá um template aprovado.",
                        fontSize = 12.sp, color = Color.Gray)
                }
            },
            confirmButton = {
                TextButton(enabled = !creating && newPhone.length in 10..15, onClick = {
                    creating = true
                    scope.launch {
                        try {
                            val id = api.createConversation(newPhone)
                            newChat = false
                            onChat(ChatSummary(id, newPhone, newPhone, "", "", 0, windowOpen = false))
                        } catch (e: Exception) { error = e.message }
                        finally { creating = false }
                    }
                }) { Text("Abrir conversa") }
            },
            dismissButton = { TextButton(onClick = { newChat = false }) { Text("Cancelar") } }
        )
    }
    if (renameChat != null) {
        AlertDialog(onDismissRequest = { renameChat = null },
            title = { Text("Renomear conversa") },
            text = {
                OutlinedTextField(value = renameValue, onValueChange = { renameValue = it },
                    label = { Text("Nome do contato") }, singleLine = true)
            },
            confirmButton = {
                TextButton(enabled = renameValue.isNotBlank(), onClick = {
                    val target = renameChat ?: return@TextButton
                    val newName = renameValue.trim()
                    renameChat = null
                    scope.launch {
                        try { api.updateConversation(target.id, "rename", newName); onRefresh() }
                        catch (e: Exception) { error = e.message }
                    }
                }) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = { renameChat = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun Avatar(name: String, chat: ChatSummary, api: PonteApi) {
    var photoLoadFailed by remember(chat.id, chat.photoVersion) { mutableStateOf(false) }
    val photo by produceState<ImageBitmap?>(initialValue = null, chat.id, chat.photoVersion, chat.hasPhoto) {
        photoLoadFailed = false
        if (chat.hasPhoto) {
            value = try {
                val file = api.downloadContactPhoto(chat.id, chat.photoVersion)
                file?.let {
                    withContext(Dispatchers.IO) {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(it.absolutePath, bounds)
                        var sample = 1
                        while (bounds.outWidth / sample > 240 || bounds.outHeight / sample > 240) sample *= 2
                        BitmapFactory.decodeFile(it.absolutePath, BitmapFactory.Options().apply {
                            inSampleSize = sample
                        })?.asImageBitmap()
                    }
                } ?: run { photoLoadFailed = true; null }
            } catch (_: Exception) {
                photoLoadFailed = true
                null
            }
        }
    }
    val photoDescription = when {
        photo != null -> "Foto de $name"
        !chat.hasPhoto -> "Nenhuma foto cadastrada para $name"
        photoLoadFailed -> "Não foi possível carregar a foto de $name"
        else -> "Carregando foto de $name"
    }
    Box(Modifier.size(49.dp).clip(CircleShape).background(Color(0xFFE4F1EA))
        .semantics { contentDescription = photoDescription }, contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), fontWeight = FontWeight.Bold, fontSize = 21.sp, color = Green)
        if (photo != null) Image(photo!!, contentDescription = "Foto de ${chat.name}",
            contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

private fun templateDisplayTitle(name: String): String = name.replace(Regex("[_-]+"), " ").trim()
    .split(Regex("\\s+")).joinToString(" ") {
        it.replaceFirstChar { char -> char.titlecase(Locale("pt", "BR")) }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatScreen(chat: ChatSummary, api: PonteApi, lifecycle: Lifecycle,
                       onBack: () -> Unit, onUnauthorized: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var messages by remember(chat.id) { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var pendingServerIds by remember(chat.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var input by remember(chat.id) { mutableStateOf("") }
    var error by remember(chat.id) { mutableStateOf<String?>(null) }
    var sending by remember(chat.id) { mutableStateOf(false) }
    var loadingOlder by remember(chat.id) { mutableStateOf(false) }
    var hasMoreOlder by remember(chat.id) { mutableStateOf(false) }
    var windowOpen by remember(chat.id) { mutableStateOf(chat.windowOpen) }
    var initialScrollDone by remember(chat.id) { mutableStateOf(false) }
    var showTemplate by remember(chat.id) { mutableStateOf(false) }
    var showInfo by remember(chat.id) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val visibleMessages = remember(messages) {
        val loadedWhatsAppIds = messages.asSequence()
            .filter { it.type != "reaction" }
            .map { it.serverMessageId.trim() }
            .filter { it.isNotBlank() }
            .toSet()
        messages.filterNot { message ->
            message.type == "reaction" &&
                (message.reactionTargetVisible ||
                    (message.reactionTargetId.isNotBlank() && message.reactionTargetId in loadedWhatsAppIds))
        }
    }
    val latestInboundMessageId = messages.asSequence()
        .filter { it.direction == "inbound" }
        .mapNotNull { it.id.toLongOrNull() }
        .maxOrNull() ?: 0L

    LaunchedEffect(chat.id, latestInboundMessageId) {
        if (latestInboundMessageId <= 0L) return@LaunchedEffect
        PonteMessagingService.applyReadThrough(context, chat.id, latestInboundMessageId)
        try {
            val serverCursor = api.markConversationRead(chat.id)
            PonteMessagingService.applyReadThrough(context, chat.id, serverCursor)
        } catch (_: Exception) { /* a lista reconcilia o cursor quando a API voltar */ }
    }

    suspend fun scrollToLatest(itemCount: Int) {
        if (itemCount <= 0) return
        yield()
        listState.scrollToItem(itemCount - 1)
        withFrameNanos { }
        listState.scrollToItem(itemCount - 1)
    }

    suspend fun mergeChangedMessages(changed: List<ChatMessage>, atBottom: Boolean) {
        if (changed.isEmpty()) return
        val pendingByServerId = pendingServerIds.entries.associate { it.value to it.key }
        val merged = messages.toMutableList()
        var stateChanged = false
        var addedNew = false
        changed.forEach { remote ->
            val pendingLocalId = pendingByServerId.entries.firstOrNull { (_, serverId) ->
                serverId == remote.id ||
                    (remote.serverMessageId.isNotBlank() && serverId == remote.serverMessageId)
            }?.key
            if (pendingLocalId != null) {
                merged.removeAll { it.id == pendingLocalId }
                pendingServerIds = pendingServerIds - pendingLocalId
                stateChanged = true
            }
            val existingIndex = merged.indexOfFirst { it.id == remote.id }
            val remoteForList = if (existingIndex >= 0 && !merged[existingIndex].contextOnly && remote.contextOnly)
                remote.copy(contextOnly = false) else remote
            if (existingIndex >= 0) {
                if (merged[existingIndex] != remoteForList) {
                    merged[existingIndex] = remoteForList
                    stateChanged = true
                }
            } else {
                merged += remoteForList
                addedNew = true
                stateChanged = true
            }
        }
        if (!stateChanged) return
        val ordered = merged.distinctBy { it.id }.sortedWith(
            compareBy<ChatMessage> { it.contextOnly }
                .thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }
        )
        messages = ordered
        if (atBottom && addedNew)
            scrollToLatest(ordered.count { it.type != "reaction" || !it.reactionTargetVisible })
    }

    LaunchedEffect(chat.id, lifecycle) {
        try {
            val cached = api.cachedLatestMessages(chat.id)
            messages = cached.messages
            pendingServerIds = cached.messages.filter { it.isPending && it.serverMessageId.isNotBlank() }
                .associate { it.id to it.serverMessageId }
            hasMoreOlder = cached.hasMore
            if (cached.messages.any { !it.isPending }) {
                // Put the existing SQLite page on screen at once, before network synchronization.
                scrollToLatest(cached.messages.count { it.type != "reaction" || !it.reactionTargetVisible })
                initialScrollDone = true
            }
        } catch (_: Exception) { }
        var firstFetch = true
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                try {
                    val hasCachedRemoteMessages = messages.any { !it.isPending }
                    if (firstFetch && !hasCachedRemoteMessages) {
                        val page = api.latestMessages(chat.id)
                        val pending = messages.filter { it.isPending }
                        messages = (page.messages + pending).distinctBy { it.id }
                            .sortedBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }
                        hasMoreOlder = page.hasMore
                        page.windowOpen?.let { windowOpen = it }
                        scrollToLatest(visibleMessages.size)
                        initialScrollDone = true
                    } else {
                        val loaded = messages.filterNot { it.isPending }
                        val afterId = loaded.mapNotNull { it.id.toLongOrNull() }
                            .maxOrNull()?.toString() ?: "0"
                        val statusIds = loaded.filter { it.direction == "outbound" }
                            .takeLast(50).map { it.id }
                        val atBottom = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
                            ?.let { it >= messages.lastIndex - 1 } ?: true
                        val sync = api.syncMessages(
                            chat.id, afterId, statusIds, pendingServerIds.values.toSet()
                        )
                        sync.windowOpen?.let { windowOpen = it }
                        mergeChangedMessages(sync.messages, atBottom)
                        if (firstFetch) scrollToLatest(visibleMessages.size)
                    }
                    firstFetch = false
                    error = null
                } catch (e: ApiException) {
                    if (e.httpStatus == 401) { onUnauthorized(); return@repeatOnLifecycle }
                    error = e.message
                } catch (e: Exception) { error = e.message }
                delay(1000)
            }
        }
    }
    LaunchedEffect(listState, chat.id) {
        snapshotFlow {
            Triple(initialScrollDone, listState.firstVisibleItemIndex, listState.isScrollInProgress)
        }.distinctUntilChanged().collect { (ready, firstVisible, scrolling) ->
            if (ready && scrolling && firstVisible <= 2 && hasMoreOlder && !loadingOlder) {
                val cursor = messages.firstOrNull { !it.isPending }?.id ?: return@collect
                val oldIndex = listState.firstVisibleItemIndex
                val oldOffset = listState.firstVisibleItemScrollOffset
                loadingOlder = true
                try {
                    val page = api.olderMessages(chat.id, cursor)
                    val additions = page.messages.filter { remote -> messages.none { it.id == remote.id } }
                    if (additions.isNotEmpty()) {
                        messages = (additions + messages).distinctBy { it.id }
                            .sortedBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }
                        hasMoreOlder = page.hasMore
                        page.windowOpen?.let { windowOpen = it }
                        listState.scrollToItem(oldIndex + additions.size, oldOffset)
                    } else {
                        hasMoreOlder = false
                    }
                } catch (e: ApiException) {
                    if (e.httpStatus == 401) onUnauthorized() else error = e.message
                    hasMoreOlder = false
                } catch (e: Exception) {
                    error = e.message
                    hasMoreOlder = false
                } finally { loadingOlder = false }
            }
        }
    }
    Scaffold(modifier = Modifier.imePadding(), topBar = {
        Row(Modifier.fillMaxWidth().background(Color(0xFF053D30)).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar",tint=Color.White) }
            Box(Modifier.clickable{showInfo=true}){ Avatar(chat.name, chat, api) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(chat.name,fontWeight=FontWeight.SemiBold,color=Color.White,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(chat.phone,color=Color(0xFFA7DFC5),fontSize=12.sp)
            }
            IconButton(onClick={showTemplate=true}) {
                Icon(Icons.Default.Description,"Enviar template",tint=Color.White)
            }
            IconButton(onClick={showInfo=true}) {
                Icon(Icons.Default.Info,"Informações",tint=Color.White)
            }
        }
    }, bottomBar = {
        Column(Modifier.background(ChatBackground)) {
            if (error != null) {
                Text(error!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp))
            }
            if (!windowOpen) {
                Button(onClick = { showTemplate = true }, enabled = !sending,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Icon(Icons.Default.Description, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Enviar template para iniciar conversa")
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
                    OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f),
                        placeholder = { Text("Mensagem") }, shape = RoundedCornerShape(24.dp), maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.White, unfocusedContainerColor = Color.White))
                    Spacer(Modifier.width(8.dp))
                    FilledIconButton(enabled = !sending && input.isNotBlank(), onClick = {
                        val text = input.trim()
                        sending = true
                        val pendingId = "pending-${UUID.randomUUID()}"
                        val pending = ChatMessage(
                            id = pendingId, text = text, direction = "outbound",
                            time = LocalTime.now().toString().take(5), status = "pending", isPending = true
                        )
                        messages = messages + pending
                        scope.launch { scrollToLatest(visibleMessages.size) }
                        scope.launch {
                            try {
                                api.cachePendingMessage(chat.id, pending)
                                val receipt = api.send(chat.id, text)
                                api.attachPendingMessageId(chat.id, pendingId, receipt.id)
                                pendingServerIds = pendingServerIds + (pendingId to receipt.id)
                                input = ""
                                error = null
                            } catch (e: Exception) {
                                try { api.removePendingMessage(chat.id, pendingId) } catch (_: Exception) { }
                                messages = messages.filterNot { it.id == pendingId }
                                error = e.message
                            }
                            finally { sending = false }
                        }
                    }, colors = IconButtonDefaults.filledIconButtonColors(containerColor = Green)) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Enviar")
                    }
                }
            }
        }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().background(ChatBackground)) {
            if (loadingOlder) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), state = listState,
                contentPadding = PaddingValues(vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visibleMessages, key = { it.id }, contentType = {
                    when { it.isPending -> "pending"; it.hasMedia -> "media"; else -> "text" }
                }) { message ->
                    ChatMessageBubble(message, api, onUnauthorized)
                }
            }
        }
    }
    if(showTemplate) ZapTemplateDialog(api, chat, onDismiss={showTemplate=false}, onSend={template, bodyParameters, headerParameters ->
        val pendingId = "pending-${UUID.randomUUID()}"
        val pending = ChatMessage(
            id = pendingId, text = "[Template] ${template.name}", direction = "outbound",
            time = LocalTime.now().toString().take(5), status = "pending", type = "template", isPending = true
        )
        messages = messages + pending
        sending = true
        try {
            api.cachePendingMessage(chat.id, pending)
            val receipt = api.sendTemplate(chat.id, template, bodyParameters, headerParameters)
            api.attachPendingMessageId(chat.id, pendingId, receipt.id)
            pendingServerIds = pendingServerIds + (pendingId to receipt.id)
            error = null
            scope.launch { scrollToLatest(visibleMessages.size) }
        } catch (e: Exception) {
            try { api.removePendingMessage(chat.id, pendingId) } catch (_: Exception) { }
            messages = messages.filterNot { it.id == pendingId }
            error = e.message
            throw e
        } finally { sending = false }
    })
    if(showInfo) ZapContactInfo(chat,onDismiss={showInfo=false})
}

@Composable
private fun ZapTemplateDialog(
    api: PonteApi,
    chat: ChatSummary,
    onDismiss: () -> Unit,
    onSend: suspend (MessageTemplate, List<String>, List<String>) -> Unit
) {
    val scope = rememberCoroutineScope()
    var templates by remember(chat.id) { mutableStateOf<List<MessageTemplate>>(emptyList()) }
    var loading by remember(chat.id) { mutableStateOf(true) }
    var loadingError by remember(chat.id) { mutableStateOf<String?>(null) }
    var sendError by remember(chat.id) { mutableStateOf<String?>(null) }
    var retryKey by remember(chat.id) { mutableIntStateOf(0) }
    var selected by remember(chat.id) { mutableStateOf<MessageTemplate?>(null) }
    var bodyValues by remember(selected) { mutableStateOf(List(selected?.variables ?: 0) { "" }) }
    var headerValues by remember(selected) { mutableStateOf(List(selected?.headerVariables ?: 0) { "" }) }
    var sending by remember(chat.id) { mutableStateOf(false) }

    LaunchedEffect(chat.id, retryKey) {
        loading = true
        loadingError = null
        try { templates = api.templates(chat.id) }
        catch (e: Exception) { loadingError = e.message ?: "Não foi possível carregar os templates." }
        finally { loading = false }
    }

    val current = selected
    val parametersComplete = current != null &&
        bodyValues.size == current.variables && headerValues.size == current.headerVariables &&
        bodyValues.all { it.isNotBlank() } && headerValues.all { it.isNotBlank() }
    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        title = {
            Text(if (current == null) "Templates aprovados" else templateDisplayTitle(current.name),
                fontSize = if (current == null) 24.sp else 20.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Carregando templates aprovados…", color = Color.Gray)
                }
                if (loadingError != null) {
                    Text(loadingError.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { retryKey++ }) { Text("Tentar novamente") }
                }
                if (!loading && loadingError == null && current == null) {
                    if (templates.isEmpty()) {
                        Text("Nenhum template aprovado compatível com envio de texto foi encontrado para este número.",
                            color = Color.Gray)
                    }
                    templates.forEach { template ->
                        OutlinedButton(
                            onClick = {
                                selected = template
                                sendError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp)
                        ) {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
                                Text(templateDisplayTitle(template.name), fontWeight = FontWeight.SemiBold,
                                    color = Ink, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if (current != null) {
                    TextButton(onClick = { selected = null; sendError = null }, enabled = !sending) {
                        Text("‹ Escolher outro template")
                    }
                    if (current.header.isNotBlank()) {
                        Text("Cabeçalho", fontWeight = FontWeight.SemiBold)
                        Text(current.header, color = Color.Gray, fontSize = 12.sp)
                    }
                    repeat(current.headerVariables) { index ->
                        OutlinedTextField(
                            value = headerValues.getOrElse(index) { "" },
                            onValueChange = { value -> headerValues = headerValues.toMutableList().also { it[index] = value } },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Parâmetro ${index + 1} do cabeçalho") }
                        )
                    }
                    if (current.body.isNotBlank()) {
                        Text("Mensagem", fontWeight = FontWeight.SemiBold)
                        Text(current.body, color = Color.Gray, fontSize = 12.sp)
                    }
                    repeat(current.variables) { index ->
                        OutlinedTextField(
                            value = bodyValues.getOrElse(index) { "" },
                            onValueChange = { value -> bodyValues = bodyValues.toMutableList().also { it[index] = value } },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Parâmetro ${index + 1} da mensagem") }
                        )
                    }
                    Text("O contato precisa ter consentido em receber mensagens.", color = Color.Gray, fontSize = 11.sp)
                }
                if (sendError != null)
                    Text(sendError.orEmpty(), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
        },
        confirmButton = {
            if (current != null) Button(
                enabled = !sending && parametersComplete,
                onClick = {
                    scope.launch {
                        sending = true
                        sendError = null
                        try {
                            onSend(current, bodyValues, headerValues)
                            onDismiss()
                        } catch (e: Exception) {
                            sendError = e.message ?: "Não foi possível enviar o template."
                        } finally { sending = false }
                    }
                }
            ) {
                if (sending) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                else Text("Enviar template")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !sending) { Text("Fechar") }
        }
    )
}

@Composable
private fun ChatMessageBubble(message: ChatMessage, api: PonteApi, onUnauthorized: () -> Unit) {
    val outbound = message.direction == "outbound"
    if (message.isPending) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Row(Modifier.clip(RoundedCornerShape(14.dp)).background(LightGreen)
                .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp, color = Green)
                Text("Carregando mensagem…", color = Ink, fontSize = 13.sp)
                Text(formatMessageTime(message.time), color = Color.Gray, fontSize = 10.sp)
            }
        }
        return
    }
    if (!message.hasMedia) {
        Row(Modifier.fillMaxWidth(),
            horizontalArrangement = if (outbound) Arrangement.End else Arrangement.Start) {
            Box(Modifier.widthIn(max = 305.dp)) {
                Column(Modifier.padding(bottom = if (message.reactions.isNotEmpty()) 12.dp else 0.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (outbound) LightGreen else Color.White)
                    .padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (message.contextOnly) {
                        Text("Mensagem original da reação, fora das mais recentes",
                            color = Color.Gray, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(3.dp))
                    }
                    Text(message.text.trim().ifBlank { "[Mensagem sem texto]" }, color = Ink, fontSize = 15.sp)
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        Text(formatMessageTime(message.time), color = Color.Gray, fontSize = 10.sp)
                        if (outbound) {
                            Spacer(Modifier.width(5.dp))
                            Text(when (message.status) {
                                "read" -> "✓✓"
                                "delivered" -> "✓✓"
                                else -> "✓"
                            }, color = if (message.status == "read") Green else Color.Gray, fontSize = 12.sp)
                        }
                    }
                    if (message.type == "reaction" && message.reactionTargetId.isNotBlank() &&
                        !message.reactionTargetVisible) {
                        Text("Mensagem original não encontrada no histórico salvo",
                            color = Color.Gray, fontSize = 10.sp)
                    }
                }
                MessageReactionChips(message.reactions,
                    Modifier.align(if (outbound) Alignment.BottomEnd else Alignment.BottomStart)
                        .padding(horizontal = 10.dp))
            }
        }
        return
    }
    val kind = resolvedMediaKind(message)
    val titleAndIcon = when (kind) {
        "image" -> Icons.Default.Image to "Imagem"
        "audio" -> Icons.Default.MusicNote to "Áudio"
        "video" -> Icons.Default.Videocam to "Vídeo"
        "sticker" -> Icons.Default.EmojiEmotions to "Sticker"
        "document" -> Icons.Default.AttachFile to "Documento"
        else -> null
    }
    var attachment by remember(message.id) { mutableStateOf<MediaAttachment?>(null) }
    var loading by remember(message.id) { mutableStateOf(false) }
    var mediaError by remember(message.id) { mutableStateOf<String?>(null) }
    var retry by remember(message.id) { mutableIntStateOf(0) }
    LaunchedEffect(message.id, message.hasMedia, message.type, message.mediaMime, message.mediaFilename, retry) {
        if (message.hasMedia) {
            loading = true
            mediaError = null
            try {
                attachment = api.downloadMedia(message.id, message.mediaFilename, message.mediaMime)
            } catch (e: Exception) {
                if (e is ApiException && e.httpStatus == 401) onUnauthorized()
                mediaError = e.message ?: "Não foi possível baixar o anexo."
            } finally {
                loading = false
            }
        }
    }

    val body = message.text.trim()
    val mediaCaption = if (kind != null) mediaCaption(body, kind, message.mediaFilename) else body
    Row(Modifier.fillMaxWidth(),
        horizontalArrangement = if (outbound) Arrangement.End else Arrangement.Start) {
        Box(Modifier.widthIn(max = 305.dp)) {
            Column(Modifier.padding(bottom = if (message.reactions.isNotEmpty()) 12.dp else 0.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (outbound) LightGreen else Color.White)
                .padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (message.contextOnly) {
                    Text("Mensagem original da reação, fora das mais recentes",
                        color = Color.Gray, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                }
                if (titleAndIcon != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(titleAndIcon.first, contentDescription = null, tint = Green,
                            modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(when (kind) {
                            "image" -> "Imagem recebida"
                            "audio" -> "Áudio recebido"
                            "video" -> "Vídeo recebido"
                            "sticker" -> "Sticker recebido"
                            else -> message.mediaFilename.ifBlank { "Documento recebido" }
                        }, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    when {
                        !message.hasMedia -> Text("Arquivo de mídia indisponível nesta mensagem.",
                            color = Color.Gray, fontSize = 12.sp)
                        loading -> Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Carregando anexo…", color = Color.Gray, fontSize = 12.sp)
                        }
                        mediaError != null -> Column {
                            Text(mediaError.orEmpty(), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                            TextButton(onClick = { retry++ }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Text("Tentar novamente")
                            }
                        }
                        attachment != null -> when (kind) {
                            "image", "sticker" -> ImageMessageContent(attachment!!, kind == "sticker")
                            "audio" -> AudioMessageContent(attachment!!)
                            "video" -> VideoMessageContent(attachment!!, isInbound = !outbound)
                            else -> OpenDocumentButton(attachment!!)
                        }
                    }
                    if (mediaCaption.isNotBlank()) {
                        Spacer(Modifier.height(5.dp))
                        Text(mediaCaption, color = Ink, fontSize = 14.sp)
                    }
                } else {
                    Text(body.ifBlank { "[Mensagem sem texto]" }, color = Ink, fontSize = 15.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    Text(formatMessageTime(message.time), color = Color.Gray, fontSize = 10.sp)
                    if (outbound) {
                        Spacer(Modifier.width(5.dp))
                        Text(when (message.status) {
                            "read" -> "✓✓"
                            "delivered" -> "✓✓"
                            else -> "✓"
                        }, color = if (message.status == "read") Green else Color.Gray, fontSize = 12.sp)
                    }
                }
                if (message.type == "reaction" && message.reactionTargetId.isNotBlank() &&
                    !message.reactionTargetVisible) {
                    Text("Mensagem original não encontrada no histórico salvo",
                        color = Color.Gray, fontSize = 10.sp)
                }
            }
            MessageReactionChips(message.reactions,
                Modifier.align(if (outbound) Alignment.BottomEnd else Alignment.BottomStart)
                    .padding(horizontal = 10.dp))
        }
    }
}

@Composable
private fun MessageReactionChips(reactions: List<MessageReaction>, modifier: Modifier = Modifier) {
    if (reactions.isEmpty()) return
    val total = reactions.sumOf { it.count }
    Row(modifier.clip(RoundedCornerShape(16.dp)).background(Color.White)
        .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        reactions.forEach { reaction ->
            Text(reaction.emoji,
                modifier = Modifier.clip(RoundedCornerShape(14.dp))
                    .background(if (reaction.mine) Color(0xFFE0F3E8) else Color(0xFFF5F7F5))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                fontSize = 13.sp)
        }
        if (total > 1) {
            Spacer(Modifier.width(3.dp))
            Text(total.toString(), color = Color.Gray, fontSize = 10.sp)
        }
    }
}

private fun mediaCaption(body: String, kind: String, filename: String): String {
    var caption = body.trim()
    if (caption.isBlank()) return ""
    if (filename.isNotBlank() && caption.equals("Anexo: $filename", ignoreCase = true)) return ""
    if (caption.startsWith("Anexo recebido:", ignoreCase = true)) {
        val detail = caption.substringAfter(':').trim()
        if (detail.equals(kind, ignoreCase = true) || detail.isBlank()) return ""
        caption = detail
    }
    val prefixes = listOf(
        "[$kind]", "[${kind.replaceFirstChar { it.uppercase() }}]",
        "[Mídia $kind]", "[Mídia recebida: $kind]"
    )
    val prefix = prefixes.firstOrNull { caption.startsWith(it, ignoreCase = true) }
    if (prefix != null) return caption.drop(prefix.length).trim()
    caption = Regex("^\\[m[ií]dia[^]]*]\\s*", RegexOption.IGNORE_CASE).replaceFirst(caption, "")
    if (caption.startsWith("Anexo:", ignoreCase = true)) return ""
    return caption
}

private fun resolvedMediaKind(message: ChatMessage): String? {
    val type = message.type.lowercase()
    if (type in setOf("image", "audio", "video", "sticker", "document")) return type
    val mime = message.mediaMime.lowercase()
    return when {
        mime.startsWith("image/") -> "image"
        mime.startsWith("audio/") -> "audio"
        mime.startsWith("video/") -> "video"
        mime.isNotBlank() -> "document"
        message.hasMedia -> "document"
        else -> null
    }
}

@Composable
private fun ImageMessageContent(attachment: MediaAttachment, sticker: Boolean) {
    var image by remember(attachment.file.absolutePath) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    LaunchedEffect(attachment.file.absolutePath) {
        image = withContext(Dispatchers.IO) { decodeMessageImage(attachment.file) }
        failed = image == null
    }
    when {
        image != null -> Image(image!!,
            contentDescription = if (sticker) "Sticker recebido" else "Imagem recebida",
            contentScale = ContentScale.Fit,
            modifier = if (sticker) Modifier.sizeIn(maxWidth = 190.dp, maxHeight = 190.dp)
                else Modifier.fillMaxWidth().heightIn(max = 280.dp))
        failed -> Text("Não foi possível abrir esta imagem.", color = MaterialTheme.colorScheme.error,
            fontSize = 12.sp)
        else -> LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

private fun decodeMessageImage(file: File): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    val maxDimension = 1800
    while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) sample *= 2
    return BitmapFactory.decodeFile(file.absolutePath,
        BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

@Composable
private fun AudioMessageContent(attachment: MediaAttachment) {
    val player = remember(attachment.file.absolutePath) { MediaPlayer() }
    var prepared by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    var playing by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    var failed by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    var duration by remember(attachment.file.absolutePath) { mutableIntStateOf(0) }
    var position by remember(attachment.file.absolutePath) { mutableIntStateOf(0) }
    DisposableEffect(player, attachment.file.absolutePath) {
        try {
            player.setOnPreparedListener {
                duration = it.duration.coerceAtLeast(0)
                prepared = true
            }
            player.setOnCompletionListener {
                playing = false
                position = 0
                it.seekTo(0)
            }
            player.setOnErrorListener { _, _, _ ->
                failed = true
                playing = false
                true
            }
            player.setDataSource(attachment.file.absolutePath)
            player.prepareAsync()
        } catch (_: Exception) {
            failed = true
        }
        onDispose { try { player.release() } catch (_: Exception) { } }
    }
    LaunchedEffect(playing, prepared, failed) {
        while (playing && prepared && !failed) {
            try { position = player.currentPosition } catch (_: Exception) { playing = false }
            delay(250)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        FilledIconButton(enabled = prepared && !failed, onClick = {
            try {
                if (playing) { player.pause(); playing = false }
                else { player.start(); playing = true }
            } catch (_: Exception) { failed = true }
        }) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (playing) "Pausar áudio" else "Reproduzir áudio")
        }
        Slider(value = position.toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
            valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
            onValueChange = { position = it.toInt() },
            onValueChangeFinished = { try { player.seekTo(position) } catch (_: Exception) { } },
            enabled = prepared && !failed, modifier = Modifier.weight(1f))
        Text(formatMediaTime(position), fontSize = 10.sp, color = Color.Gray)
    }
    if (failed) Text("O Android não conseguiu reproduzir este áudio.",
        color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
}

@Composable
private fun VideoMessageContent(attachment: MediaAttachment, isInbound: Boolean) {
    var view by remember(attachment.file.absolutePath) { mutableStateOf<VideoView?>(null) }
    var videoPlayer by remember(attachment.file.absolutePath) { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    var playing by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    var failed by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    var loopAsSticker by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    var showFullscreen by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    var thumbnail by remember(attachment.file.absolutePath) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(attachment.file.absolutePath) {
        val preview = withContext(Dispatchers.IO) { decodeVideoPreview(attachment.file, isInbound) }
        thumbnail = preview.thumbnail
        loopAsSticker = preview.loopAsSticker
    }
    LaunchedEffect(prepared, loopAsSticker, failed) {
        if (prepared && loopAsSticker && !failed) {
            try {
                videoPlayer?.isLooping = true
                view?.setMediaController(null)
                view?.start()
                playing = true
            } catch (_: Exception) {
                failed = true
                playing = false
            }
        }
    }
    DisposableEffect(attachment.file.absolutePath) {
        onDispose { try { view?.stopPlayback() } catch (_: Exception) { } }
    }
    Box(
        modifier = Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { context ->
                VideoView(context).apply {
                    val controller = MediaController(context)
                    controller.setAnchorView(this)
                    setMediaController(controller)
                    setOnPreparedListener { player ->
                        videoPlayer = player
                        prepared = true
                        failed = false
                    }
                    setOnCompletionListener { playing = false }
                    setOnErrorListener { _, _, _ ->
                        failed = true
                        prepared = false
                        playing = false
                        true
                    }
                    setVideoURI(Uri.fromFile(attachment.file))
                    view = this
                }
            },
            modifier = Modifier.matchParentSize()
        )
        if (!playing && !failed && thumbnail != null) {
            Image(thumbnail!!, contentDescription = "Prévia do vídeo",
                contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        when {
            failed -> Text("O Android não conseguiu reproduzir este vídeo.",
                color = Color.White, fontSize = 12.sp)
            !prepared -> CircularProgressIndicator(color = Color.White)
            !playing && !loopAsSticker -> IconButton(
                onClick = {
                    try {
                        view?.start()
                        playing = true
                    } catch (_: Exception) {
                        failed = true
                    }
                },
                modifier = Modifier.size(64.dp).background(Green.copy(alpha = 0.92f), CircleShape)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = "Reproduzir vídeo",
                    tint = Color.White, modifier = Modifier.size(38.dp))
            }
        }
        if (prepared && !failed) {
            IconButton(
                onClick = {
                    try {
                        view?.pause()
                        playing = false
                        showFullscreen = true
                    } catch (_: Exception) {
                        failed = true
                    }
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.64f), CircleShape)
            ) {
                Icon(Icons.Default.Fullscreen, contentDescription = "Vídeo em tela cheia",
                    tint = Color.White)
            }
        }
    }
    if (showFullscreen) FullscreenVideoDialog(attachment, loopAsSticker) {
        showFullscreen = false
        if (loopAsSticker) {
            try {
                view?.start()
                playing = true
            } catch (_: Exception) {
                failed = true
            }
        }
    }
}

@Composable
private fun FullscreenVideoDialog(
    attachment: MediaAttachment,
    loopAsSticker: Boolean,
    onDismiss: () -> Unit
) {
    var view by remember(attachment.file.absolutePath) { mutableStateOf<VideoView?>(null) }
    var failed by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(dialogWindow) {
            if (dialogWindow != null) {
                WindowCompat.setDecorFitsSystemWindows(dialogWindow, false)
                WindowInsetsControllerCompat(dialogWindow, dialogWindow.decorView).apply {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
            }
            onDispose {
                if (dialogWindow != null) {
                    WindowInsetsControllerCompat(dialogWindow, dialogWindow.decorView)
                        .show(WindowInsetsCompat.Type.systemBars())
                    WindowCompat.setDecorFitsSystemWindows(dialogWindow, true)
                }
                try { view?.stopPlayback() } catch (_: Exception) { }
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { context ->
                    VideoView(context).apply {
                        if (!loopAsSticker) {
                            val controller = MediaController(context)
                            controller.setAnchorView(this)
                            setMediaController(controller)
                        }
                        setOnPreparedListener {
                            it.isLooping = loopAsSticker
                            it.start()
                        }
                        setOnErrorListener { _, _, _ -> failed = true; true }
                        setVideoURI(Uri.fromFile(attachment.file))
                        view = this
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            if (failed) Text("O Android não conseguiu reproduzir este vídeo.",
                color = Color.White, fontSize = 14.sp)
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                    .background(Color.Black.copy(alpha = 0.64f), CircleShape)
            ) {
                Icon(Icons.Default.Close, contentDescription = "Fechar vídeo",
                    tint = Color.White)
            }
        }
    }
}

private data class VideoPreview(val thumbnail: ImageBitmap?, val loopAsSticker: Boolean)

private fun decodeVideoPreview(file: File, isInbound: Boolean): VideoPreview {
    val thumbnailFile = File(file.parentFile, file.name.removeSuffix(".media") + ".thumb.jpg")
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            ?.toIntOrNull() ?: 0
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            ?.toIntOrNull() ?: 0
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            ?.toIntOrNull() ?: 0
        val displayWidth = if (rotation == 90 || rotation == 270) height else width
        val displayHeight = if (rotation == 90 || rotation == 270) width else height
        val loopAsSticker = isInbound && durationMs in 1L..6000L &&
            displayWidth in 1..320 && displayHeight in 1..320
        val thumbnail = BitmapFactory.decodeFile(thumbnailFile.absolutePath)?.asImageBitmap()
            ?: runCatching {
                val frame = if (Build.VERSION.SDK_INT >= 27) {
                    retriever.getScaledFrameAtTime(0L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 960, 960)
                } else {
                    retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } ?: return@runCatching null
                val scale = minOf(1f, 960f / maxOf(frame.width, frame.height).coerceAtLeast(1))
                val scaled = if (scale < 1f) Bitmap.createScaledBitmap(frame,
                    (frame.width * scale).toInt().coerceAtLeast(1),
                    (frame.height * scale).toInt().coerceAtLeast(1), true) else frame
                try {
                    thumbnailFile.outputStream().use {
                        scaled.compress(Bitmap.CompressFormat.JPEG, 82, it)
                    }
                } catch (_: Exception) { }
                scaled.asImageBitmap()
            }.getOrNull()
        VideoPreview(thumbnail, loopAsSticker)
    } catch (_: Exception) {
        VideoPreview(null, false)
    } finally {
        try { retriever.release() } catch (_: Exception) { }
    }
}

@Composable
private fun OpenDocumentButton(attachment: MediaAttachment) {
    val context = LocalContext.current
    var error by remember(attachment.file.absolutePath) { mutableStateOf(false) }
    OutlinedButton(onClick = {
        try {
            val uri = FileProvider.getUriForFile(context,
                "${BuildConfig.APPLICATION_ID}.fileprovider", attachment.file)
            val mime = attachment.mimeType.ifBlank { "application/octet-stream" }
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(intent, "Abrir anexo"))
            error = false
        } catch (_: ActivityNotFoundException) {
            error = true
            Toast.makeText(context, "Não há aplicativo para abrir este arquivo.", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            error = true
        }
    }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
        Spacer(Modifier.width(6.dp))
        Text("Abrir ${attachment.filename.ifBlank { "anexo" }}", maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
    if (error) Text("Não foi possível abrir o arquivo.", color = MaterialTheme.colorScheme.error,
        fontSize = 12.sp)
}

private fun formatMediaTime(milliseconds: Int): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
