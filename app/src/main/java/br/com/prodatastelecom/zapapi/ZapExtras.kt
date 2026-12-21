package br.com.prodatastelecom.zapapi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged

private val ZapGreen=Color(0xFF087B61)
private val ZapInk=Color(0xFF193D31)

@Composable
fun ZapExtras(tab:Int,api:PonteApi,onChat:(ChatSummary)->Unit) {
    var conversations by remember { mutableStateOf<List<ChatSummary>>(emptyList()) }
    var contactHasMore by remember { mutableStateOf(false) }
    var contactCursor by remember { mutableStateOf<String?>(null) }
    var loadingMoreContacts by remember { mutableStateOf(false) }
    var tenantSummary by remember { mutableStateOf<TenantSummary?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    val contactsListState = rememberLazyListState()
    LaunchedEffect(tab, reloadKey) {
        error=null
        if (tab == 1 || tab == 3) {
            loading = true
            try {
                if (tab == 1) {
                    contactHasMore=false
                    contactCursor=null
                    val cached=api.cachedConversations("all",20)
                    conversations=cached
                    loading=cached.isEmpty()
                    val page=api.conversationPage("all",20)
                    conversations=page.conversations
                    contactCursor=page.nextCursor
                    contactHasMore=page.hasMore&&!page.nextCursor.isNullOrBlank()
                    api.cacheLoadedConversations("all",page.conversations,page.conversations.size)
                } else tenantSummary=api.tenantSummary()
            } catch(e:Exception) { error=e.message ?: "Não foi possível carregar os dados." }
            finally { loading = false }
        }
    }
    val currentContacts by rememberUpdatedState(conversations)
    val currentContactHasMore by rememberUpdatedState(contactHasMore)
    val currentContactCursor by rememberUpdatedState(contactCursor)
    val currentContactLoadingMore by rememberUpdatedState(loadingMoreContacts)
    LaunchedEffect(tab,reloadKey) {
        if(tab!=1)return@LaunchedEffect
        snapshotFlow {
            val lastVisible=contactsListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index?:-1
            lastVisible>=(contactsListState.layoutInfo.totalItemsCount-5).coerceAtLeast(0)
        }.distinctUntilChanged().collect { nearEnd ->
            val cursor=currentContactCursor
            if(nearEnd&&currentContactHasMore&&!currentContactLoadingMore&&!cursor.isNullOrBlank()) {
                loadingMoreContacts=true
                try {
                    val page=api.conversationPage("all",20,cursor)
                    val loaded=(currentContacts+page.conversations).distinctBy { it.id }
                    conversations=loaded
                    contactCursor=page.nextCursor
                    contactHasMore=page.hasMore&&!page.nextCursor.isNullOrBlank()
                    if(page.conversations.isNotEmpty())
                        api.cacheLoadedConversations("all",loaded,loaded.size)
                } catch(e:Exception) {
                    error=e.message ?: "Não foi possível carregar mais contatos."
                } finally { loadingMoreContacts=false }
            }
        }
    }
    Column(Modifier.fillMaxSize().background(Color(0xFFF6FAF7)).padding(16.dp)) {
        if(error!=null) Text(error.orEmpty(),color=MaterialTheme.colorScheme.error)
        if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        when(tab) {
            1 -> {
                Text("Contatos",fontSize=22.sp,fontWeight=FontWeight.Bold,color=ZapInk)
                Text("Contatos com conversas registradas",color=Color.Gray,fontSize=12.sp)
                Spacer(Modifier.height(14.dp))
                if(!loading && error==null && conversations.isEmpty())
                    EmptyZap("Nenhum contato","As conversas recebidas aparecerão aqui.")
                LazyColumn(state=contactsListState) {
                    items(conversations,key={it.id}) { item ->
                        Row(Modifier.fillMaxWidth().clickable { onChat(item) }
                            .padding(vertical=13.dp),verticalAlignment=Alignment.CenterVertically) {
                            ZapInitial(item.name)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.name,color=ZapInk,fontWeight=FontWeight.SemiBold)
                                Text("+"+item.phone,color=Color.Gray,fontSize=12.sp)
                            }
                            Icon(Icons.Default.ChevronRight,null,tint=Color.Gray)
                        }
                        HorizontalDivider(color=Color(0xFFE3ECE7))
                    }
                    if(loadingMoreContacts) {
                        item(key="contact-page-loading") {
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=10.dp))
                        }
                    }
                }
            }
            2 -> {
                Text("Templates oficiais",fontSize=22.sp,fontWeight=FontWeight.Bold,color=ZapInk)
                Text("Modelos aprovados pela Meta",color=Color.Gray,fontSize=12.sp)
                Spacer(Modifier.height(14.dp))
                EmptyZap("Templates disponíveis na conversa",
                    "Abra a conversa do contato e toque no ícone de documento. Fora da janela de 24 horas, o app mostra o botão para enviar um template aprovado.")
            }
            else -> {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Text("Mais",fontSize=22.sp,fontWeight=FontWeight.Bold,color=ZapInk)
                    Text("Informações da sua empresa e uso do ZapApi",color=Color.Gray,fontSize=12.sp)
                    Spacer(Modifier.height(14.dp))
                    if (loading && tenantSummary == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (error != null) {
                        Text(error.orEmpty(),color=MaterialTheme.colorScheme.error)
                        TextButton(onClick={reloadKey++}) { Text("Tentar novamente") }
                    }
                    val summary = tenantSummary
                    if (summary != null) {
                        Card(colors=CardDefaults.cardColors(containerColor=Color.White),
                            shape=RoundedCornerShape(16.dp)) {
                            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Box(Modifier.size(46.dp).clip(CircleShape).background(Color(0xFFDAF3E5)),
                                        contentAlignment=Alignment.Center) {
                                        Icon(Icons.Default.Business,null,tint=ZapGreen)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(summary.name,fontWeight=FontWeight.Bold,color=ZapInk,fontSize=18.sp)
                                        if(summary.slug.isNotBlank())
                                            Text("Identificador: ${summary.slug}",color=Color.Gray,fontSize=12.sp)
                                    }
                                }
                                HorizontalDivider(Modifier.padding(vertical=14.dp))
                                SummaryInfoRow("Plano",summary.planName)
                                Spacer(Modifier.height(9.dp))
                                SummaryInfoRow("Assinatura",subscriptionLabel(summary.subscriptionStatus))
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Text("Uso da conta",fontSize=17.sp,fontWeight=FontWeight.Bold,color=ZapInk)
                        Text("Dados consolidados pelo ZapApi",color=Color.Gray,fontSize=12.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            SummaryStatCard(
                                title="Números ativos",
                                value=summary.activeNumbers.toString(),
                                detail=if(summary.maxNumbers>0) "Limite do plano: ${summary.maxNumbers}" else "Conectados à empresa",
                                icon=Icons.Default.Smartphone,
                                modifier=Modifier.weight(1f)
                            )
                            SummaryStatCard(
                                title="Contatos",
                                value=summary.contacts.toString(),
                                detail="Registrados no tenant",
                                icon=Icons.Default.People,
                                modifier=Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        SummaryStatCard(
                            title="Mensagens nos últimos 30 dias",
                            value=summary.messagesLast30Days.toString(),
                            detail="Mensagens registradas em todos os números ativos e anteriores",
                            icon=Icons.AutoMirrored.Filled.Chat,
                            modifier=Modifier.fillMaxWidth()
                        )
                    } else if (!loading && error == null) {
                        Text("As informações da empresa não estão disponíveis.",color=Color.Gray)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("As informações e estatísticas são vinculadas à sua conta e carregadas do servidor.",
                        color=Color.Gray,fontSize=12.sp)
                }
            }
        }
    }
}

@Composable
private fun SummaryInfoRow(label:String,value:String) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
        verticalAlignment=Alignment.CenterVertically) {
        Text(label,color=Color.Gray,fontSize=13.sp)
        Text(value,color=ZapInk,fontWeight=FontWeight.SemiBold,fontSize=13.sp)
    }
}

@Composable
private fun SummaryStatCard(
    title:String,
    value:String,
    detail:String,
    icon:androidx.compose.ui.graphics.vector.ImageVector,
    modifier:Modifier=Modifier
) {
    Card(modifier=modifier,colors=CardDefaults.cardColors(containerColor=Color.White),
        shape=RoundedCornerShape(15.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Icon(icon,null,tint=ZapGreen,modifier=Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                Text(title,color=Color.Gray,fontSize=12.sp,fontWeight=FontWeight.Medium)
            }
            Spacer(Modifier.height(10.dp))
            Text(value,color=ZapInk,fontWeight=FontWeight.Bold,fontSize=23.sp)
            Text(detail,color=Color.Gray,fontSize=11.sp)
        }
    }
}

private fun subscriptionLabel(value:String):String = when(value.lowercase()) {
    "active" -> "Ativa"
    "pending_activation" -> "Aguardando ativação"
    "suspended" -> "Suspensa"
    "cancelled" -> "Cancelada"
    else -> "Não informado"
}

@Composable
private fun ZapInitial(name:String) {
    Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0xFFDAF3E5)),
        contentAlignment=Alignment.Center) {
        Text(name.take(1).uppercase(),color=ZapGreen,fontWeight=FontWeight.Bold,fontSize=20.sp)
    }
}

@Composable
private fun EmptyZap(title:String,subtitle:String) {
    Column(Modifier.fillMaxWidth().padding(vertical=42.dp),
        horizontalAlignment=Alignment.CenterHorizontally) {
        Icon(Icons.Default.Forum,null,tint=ZapGreen,modifier=Modifier.size(42.dp))
        Spacer(Modifier.height(9.dp))
        Text(title,fontWeight=FontWeight.SemiBold,color=ZapInk)
        Text(subtitle,color=Color.Gray,fontSize=12.sp)
    }
}

@Composable
fun ZapContactInfo(chat:ChatSummary,onDismiss:()->Unit) {
    AlertDialog(onDismissRequest=onDismiss,title={Text("Dados do contato")},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(chat.name,fontSize=18.sp,fontWeight=FontWeight.Bold)
            Text("+"+chat.phone)
            HorizontalDivider()
            Text("Contato da conta Meta vinculada ao seu tenant.",
                color=Color.Gray,fontSize=12.sp)
            Text("Etiquetas e dados de reservas serão integrados futuramente.",
                color=Color.Gray,fontSize=12.sp)
        }},
        confirmButton={TextButton(onClick=onDismiss){Text("Fechar")}}
    )
}
