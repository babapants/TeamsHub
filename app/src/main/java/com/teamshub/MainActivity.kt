package com.teamshub

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data class Chat(val id: String, val title: String) : Screen
    data class Team(val id: String, val title: String) : Screen
    data class Channel(val teamId: String, val id: String, val title: String) : Screen
    data class Files(val teamId: String, val driveId: String?, val itemId: String?, val title: String) : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val auth = Auth(this)
        val graph = Graph { auth.token() }
        setContent { MaterialTheme { App(auth, graph) } }
    }
}

@Composable
fun <T> Async(key: Any, load: suspend () -> T, content: @Composable (T) -> Unit) {
    val st by produceState<Result<T>?>(null, key) { value = null; value = runCatching { load() } }
    val r = st
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            r == null -> CircularProgressIndicator()
            r.isFailure -> Text("Error: ${r.exceptionOrNull()?.message}", Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.error)
            else -> content(r.getOrThrow())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(auth: Auth, graph: Graph) {
    if (!auth.signedIn) { SignIn(auth); return }
    var stack by remember { mutableStateOf(listOf<Screen>(Screen.Home)) }
    fun push(s: Screen) { stack = stack + s }
    BackHandler(stack.size > 1) { stack = stack.dropLast(1) }
    val cur = stack.last()
    val title = when (cur) {
        Screen.Home -> "Teams Hub"
        is Screen.Chat -> cur.title
        is Screen.Team -> cur.title
        is Screen.Channel -> "# ${cur.title}"
        is Screen.Files -> cur.title
    }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(title, maxLines = 1) },
            navigationIcon = { if (stack.size > 1) TextButton({ stack = stack.dropLast(1) }) { Text("Back") } },
            actions = { if (stack.size == 1) TextButton({ auth.signOut() }) { Text("Sign out") } }
        )
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().imePadding()) {
            when (cur) {
                Screen.Home -> Home(graph, ::push)
                is Screen.Chat -> Conversation(cur, { graph.chatMessages(cur.id) }, { graph.sendChat(cur.id, it) })
                is Screen.Team -> TeamScreen(graph, cur, ::push)
                is Screen.Channel -> Conversation(cur, { graph.channelMessages(cur.teamId, cur.id) },
                    { graph.sendChannel(cur.teamId, cur.id, it) })
                is Screen.Files -> FilesScreen(graph, cur, ::push)
            }
        }
    }
}

@Composable
fun SignIn(auth: Auth) {
    var cid by remember { mutableStateOf(auth.clientId) }
    var tenant by remember { mutableStateOf(auth.tenant) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        auth.handle(it.data)
    }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Teams Hub", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(cid, { cid = it }, label = { Text("Application (client) ID") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(tenant, { tenant = it }, label = { Text("Tenant ID (or 'organizations')") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        Button(enabled = cid.isNotBlank(), onClick = {
            auth.saveConfig(cid, tenant); launcher.launch(auth.loginIntent())
        }) { Text("Sign in with Microsoft") }
        auth.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp)) }
        Text("Redirect URI to register: ${Auth.REDIRECT}", Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun Home(graph: Graph, push: (Screen) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    Column {
        TabRow(tab) {
            Tab(tab == 0, { tab = 0 }) { Text("Chats", Modifier.padding(12.dp)) }
            Tab(tab == 1, { tab = 1 }) { Text("Teams", Modifier.padding(12.dp)) }
        }
        if (tab == 0) Async("chats", { graph.chats() }) { list ->
            ItemList(list) { push(Screen.Chat(it.id, it.title)) }
        } else Async("teams", { graph.teams() }) { list ->
            ItemList(list) { push(Screen.Team(it.id, it.title)) }
        }
    }
}

@Composable
fun ItemList(list: List<Item>, onClick: (Item) -> Unit) {
    if (list.isEmpty()) { Text("Nothing here."); return }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list) {
            ListItem(
                headlineContent = { Text(it.title, maxLines = 1) },
                supportingContent = if (it.sub.isNotBlank()) ({ Text(it.sub, maxLines = 1) }) else null,
                modifier = Modifier.clickable { onClick(it) })
            HorizontalDivider()
        }
    }
}

@Composable
fun TeamScreen(graph: Graph, t: Screen.Team, push: (Screen) -> Unit) {
    Async(t.id, { graph.channels(t.id) }) { chans ->
        val all = listOf(Item("files", "Team site files", "SharePoint document library")) + chans
        ItemList(all) {
            if (it.id == "files" && it.title == "Team site files") push(Screen.Files(t.id, null, null, "Files"))
            else push(Screen.Channel(t.id, it.id, it.title))
        }
    }
}

@Composable
fun FilesScreen(graph: Graph, f: Screen.Files, push: (Screen) -> Unit) {
    val uri = LocalUriHandler.current
    Async(f, { graph.files(f.teamId, f.driveId, f.itemId) }) { list ->
        ItemList(list) {
            if (it.isFolder) push(Screen.Files(f.teamId, it.driveId, it.id, it.title))
            else if (it.url.isNotBlank()) uri.openUri(it.url)
        }
    }
}

@Composable
fun Conversation(s: Screen, load: suspend () -> List<Msg>, send: suspend (String) -> Unit) {
    var refresh by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            Async(s to refresh, load) { msgs ->
                val ls = rememberLazyListState()
                LaunchedEffect(msgs.size) { if (msgs.isNotEmpty()) ls.scrollToItem(msgs.size - 1) }
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), state = ls) {
                    items(msgs) { m ->
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Text("${m.from}  ·  ${m.time}", style = MaterialTheme.typography.labelSmall)
                            Text(m.text.ifBlank { "(attachment or card)" })
                        }
                    }
                }
            }
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text("Message") })
            Spacer(Modifier.width(8.dp))
            Button(enabled = text.isNotBlank(), onClick = {
                val t = text
                scope.launch {
                    runCatching { send(t) }
                        .onSuccess { text = ""; err = null; refresh++ }
                        .onFailure { err = it.message }
                }
            }) { Text("Send") }
        }
    }
}
