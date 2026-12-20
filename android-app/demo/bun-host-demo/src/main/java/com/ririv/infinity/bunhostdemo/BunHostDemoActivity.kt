package com.ririv.infinity.bunhostdemo

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.ririv.infinity.bunsdk.runtime.BunCliPlugin
import com.ririv.infinity.bunsdk.runtime.BunRuntime
import com.ririv.infinity.nativecli.NativeCliRegistry
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val LOG_TAG = "BunHostDemo"
private const val DEFAULT_GET_URL = "https://www.qq.com/"
private const val DEFAULT_POST_URL = "https://postman-echo.com/post"
private const val DEFAULT_POST_JSON = """{"hello":"bun","source":"android-app"}"""
private const val SCRIPT_FILE_NAME = "bun_https_probe.js"
private const val PROCESS_TIMEOUT_SECONDS = 20L
private const val EXTRA_AUTO_RUN = "auto_run"
private const val EXTRA_GET_URL = "get_url"
private const val EXTRA_POST_URL = "post_url"

class BunHostDemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val autoRun = intent.getBooleanExtra(EXTRA_AUTO_RUN, false)
        val initialGetUrl = intent.getStringExtra(EXTRA_GET_URL) ?: DEFAULT_GET_URL
        val initialPostUrl = intent.getStringExtra(EXTRA_POST_URL) ?: DEFAULT_POST_URL
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    BunHostDemoScreen(
                        appContext = applicationContext,
                        autoRun = autoRun,
                        initialGetUrl = initialGetUrl,
                        initialPostUrl = initialPostUrl
                    )
                }
            }
        }
    }
}

@Composable
private fun BunHostDemoScreen(
    appContext: Context,
    autoRun: Boolean,
    initialGetUrl: String,
    initialPostUrl: String
) {
    val scope = rememberCoroutineScope()
    val nativeRuntimeDir = remember(appContext) { File(appContext.applicationInfo.nativeLibraryDir) }
    var getUrl by remember { mutableStateOf(initialGetUrl) }
    var postUrl by remember { mutableStateOf(initialPostUrl) }
    var output by remember { mutableStateOf("等待执行") }
    var running by remember { mutableStateOf(false) }

    LaunchedEffect(autoRun) {
        if (!autoRun || running) {
            return@LaunchedEffect
        }
        running = true
        output = autoRunAll(appContext, getUrl, postUrl)
        Log.i(LOG_TAG, output)
        running = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Bun Android Host Probe", style = MaterialTheme.typography.headlineSmall)
        Text("运行库目录：${nativeRuntimeDir.absolutePath}")

        OutlinedTextField(
            value = getUrl,
            onValueChange = { getUrl = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("GET URL") },
            singleLine = true
        )

        OutlinedTextField(
            value = postUrl,
            onValueChange = { postUrl = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("POST URL") },
            singleLine = true
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = {
                    running = true
                    scope.launch {
                        output = runNamedAction("sync bun root") {
                            inspectPackagedBunRuntime(appContext)
                        }
                        running = false
                    }
                },
                enabled = !running
            ) {
                Text("检查 Bun")
            }

            Button(
                onClick = {
                    running = true
                    scope.launch {
                        output = runNamedAction("kotlin https") {
                            runKotlinHttps(getUrl)
                        }
                        running = false
                    }
                },
                enabled = !running
            ) {
                Text("Kotlin HTTPS")
            }
        }

        Button(
            onClick = {
                running = true
                scope.launch {
                    output = runNamedAction("bun https") {
                        runBunHttps(appContext, getUrl)
                    }
                    running = false
                }
            },
            enabled = !running
        ) {
            Text("Bun HTTPS")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = {
                    running = true
                    scope.launch {
                        output = runNamedAction("kotlin post") {
                            runKotlinJsonPost(postUrl, DEFAULT_POST_JSON)
                        }
                        running = false
                    }
                },
                enabled = !running
            ) {
                Text("Kotlin POST")
            }

            Button(
                onClick = {
                    running = true
                    scope.launch {
                        output = runNamedAction("bun post") {
                            runBunJsonPost(appContext, postUrl, DEFAULT_POST_JSON)
                        }
                        running = false
                    }
                },
                enabled = !running
            ) {
                Text("Bun POST")
            }
        }

        Text(
            text = output,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 240.dp),
            fontFamily = FontFamily.Monospace
        )
    }
}

private suspend fun runNamedAction(name: String, action: suspend () -> String): String {
    return try {
        action().also { Log.i(LOG_TAG, "$name result\n$it") }
    } catch (e: Exception) {
        Log.e(LOG_TAG, "$name failed", e)
        "$name failed\n${e.stackTraceToString()}"
    }
}

private suspend fun autoRunAll(context: Context, getUrl: String, postUrl: String): String {
    val runtime = runNamedAction("inspect bun runtime") {
        inspectPackagedBunRuntime(context)
    }
    val kotlinGet = runNamedAction("kotlin https") {
        runKotlinHttps(getUrl)
    }
    val bunGet = runNamedAction("bun https") {
        runBunHttps(context, getUrl)
    }
    val kotlinPost = runNamedAction("kotlin post") {
        runKotlinJsonPost(postUrl, DEFAULT_POST_JSON)
    }
    val bunPost = runNamedAction("bun post") {
        runBunJsonPost(context, postUrl, DEFAULT_POST_JSON)
    }
    return buildString {
        appendLine("== bun runtime ==")
        appendLine(runtime)
        appendLine()
        appendLine("== kotlin get ==")
        appendLine(kotlinGet)
        appendLine()
        appendLine("== bun get ==")
        appendLine(bunGet)
        appendLine()
        appendLine("== kotlin post ==")
        appendLine(kotlinPost)
        appendLine()
        appendLine("== bun post ==")
        appendLine(bunPost)
    }.trim()
}

private suspend fun inspectPackagedBunRuntime(context: Context): String = withContext(Dispatchers.IO) {
    val nativeRuntimeDir = File(context.applicationInfo.nativeLibraryDir)
    val extractedRuntimeLibDir = BunRuntime.extractIfNeeded(context)
    val bunExe = BunRuntime.getPackagedExecutable(context)
    if (!bunExe.isFile) {
        return@withContext buildString {
            appendLine("未找到内嵌 Bun 可执行文件")
            appendLine("nativeRuntimeDir: ${nativeRuntimeDir.absolutePath}")
            appendLine(describeTree(nativeRuntimeDir))
        }.trim()
    }
    """
        检查完成
        nativeRuntimeDir: ${nativeRuntimeDir.absolutePath}
        bun: ${bunExe.absolutePath}
        nativeTree:
        ${describeTree(nativeRuntimeDir)}
        extractedRuntimeLibDir: ${extractedRuntimeLibDir.absolutePath}
        extractedTree:
        ${describeTree(extractedRuntimeLibDir)}
    """.trimIndent()
}

private suspend fun runKotlinHttps(url: String): String = withContext(Dispatchers.IO) {
    val result = performHttpRequest(url = url, method = "GET")
    return@withContext buildString {
        appendLine("kotlin https ok")
        appendLine("method: GET")
        appendLine("status: ${result.status}")
        appendLine("finalUrl: ${result.finalUrl}")
        appendLine("bodyPreview:")
        append(result.body.take(400))
    }.trim()
}

private suspend fun runKotlinJsonPost(url: String, jsonBody: String): String = withContext(Dispatchers.IO) {
    val result = performHttpRequest(
        url = url,
        method = "POST",
        body = jsonBody,
        contentType = "application/json; charset=utf-8"
    )
    return@withContext buildString {
        appendLine("kotlin post ok")
        appendLine("method: POST")
        appendLine("status: ${result.status}")
        appendLine("finalUrl: ${result.finalUrl}")
        appendLine("bodyPreview:")
        append(result.body.take(400))
    }.trim()
}

private data class HttpResult(
    val status: Int,
    val finalUrl: URL,
    val body: String
)

private fun performHttpRequest(
    url: String,
    method: String,
    body: String? = null,
    contentType: String? = null
): HttpResult {
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 10_000
        requestMethod = method
        instanceFollowRedirects = true
        if (body != null) {
            doOutput = true
            setRequestProperty("Content-Type", contentType ?: "application/octet-stream")
        }
    }
    return try {
        if (body != null) {
            connection.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(body)
            }
        }
        val status = connection.responseCode
        val stream = if (status >= 400) connection.errorStream else connection.inputStream
        val responseBody = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        HttpResult(status = status, finalUrl = connection.url, body = responseBody)
    } finally {
        connection.disconnect()
    }
}

private suspend fun runBunHttps(context: Context, url: String): String = withContext(Dispatchers.IO) {
    runBunHttp(
        context = context,
        method = "GET",
        url = url,
        jsonBody = null
    )
}

private suspend fun runBunJsonPost(context: Context, url: String, jsonBody: String): String = withContext(Dispatchers.IO) {
    runBunHttp(
        context = context,
        method = "POST",
        url = url,
        jsonBody = jsonBody
    )
}

private suspend fun runBunHttp(
    context: Context,
    method: String,
    url: String,
    jsonBody: String?
): String {
    val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
    val extractedRuntimeLibDir = BunRuntime.extractIfNeeded(context)
    val bunExe = BunRuntime.getPackagedExecutable(context)
    if (!bunExe.isFile) {
        return buildString {
            appendLine("未找到 Bun 可执行文件")
            appendLine("nativeRuntimeDir: ${nativeLibDir.absolutePath}")
            appendLine(describeTree(nativeLibDir))
        }.trim()
    }
    if (!nativeLibDir.isDirectory) {
        return buildString {
            appendLine("未找到 Bun 运行库目录：${nativeLibDir.absolutePath}")
            appendLine("bun: ${bunExe.absolutePath}")
            appendLine("nativeRuntimeDir: ${nativeLibDir.absolutePath}")
            appendLine(describeTree(nativeLibDir))
        }.trim()
    }

    val scriptFile = context.ensureProbeScript()
    val processBuilder = ProcessBuilder(
        bunExe.absolutePath,
        scriptFile.absolutePath,
        method,
        url
    )
    if (jsonBody != null) {
        processBuilder.command().add(jsonBody)
    }
    processBuilder.directory(context.filesDir)
    processBuilder.redirectErrorStream(true)
    processBuilder.environment().putAll(
        NativeCliRegistry.installAll(context, BunCliPlugin).env
    )

    val process = processBuilder.start()
    val output = StringBuilder()
    val readerThread = thread(name = "bun-host-demo-reader") {
        process.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                synchronized(output) {
                    output.appendLine(line)
                }
            }
        }
    }

    val finished = process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    if (!finished) {
        process.destroy()
        if (!process.waitFor(2, TimeUnit.SECONDS)) {
            process.destroyForcibly()
        }
        readerThread.join(1_000)
        return buildString {
            appendLine("bun $method timeout")
            appendLine("url: $url")
            appendLine("bun: ${bunExe.absolutePath}")
            appendLine("nativeRuntimeDir: ${nativeLibDir.absolutePath}")
            appendLine("extractedRuntimeLibDir: ${extractedRuntimeLibDir.absolutePath}")
            append(output.toString())
        }.trim()
    }

    readerThread.join(1_000)
    val exitCode = process.exitValue()
    return buildString {
        appendLine("bun ${method.lowercase()} finished")
        appendLine("exitCode: $exitCode")
        appendLine("url: $url")
        append(output.toString())
    }.trim()
}

private fun Context.ensureProbeScript(): File {
    val scriptFile = File(filesDir, SCRIPT_FILE_NAME)
    scriptFile.writeText(
        """
            const method = (process.argv[2] ?? "GET").toUpperCase();
            const url = process.argv[3] ?? "https://example.com";
            const jsonBody = process.argv[4] ?? null;
            const controller = new AbortController();
            const timer = setTimeout(() => controller.abort(new Error("timeout")), 10000);
            try {
              const options = { method, signal: controller.signal };
              if (jsonBody !== null) {
                options.headers = { "content-type": "application/json; charset=utf-8" };
                options.body = jsonBody;
              }
              const response = await fetch(url, options);
              const body = await response.text();
              console.log(JSON.stringify({
                ok: true,
                method,
                status: response.status,
                url: response.url,
                bodyPreview: body.slice(0, 400),
              }, null, 2));
            } catch (error) {
              console.error(JSON.stringify({
                ok: false,
                error: String(error),
                stack: error?.stack ?? null,
              }, null, 2));
              process.exitCode = 1;
            } finally {
              clearTimeout(timer);
            }
        """.trimIndent()
    )
    return scriptFile
}

private fun describeTree(root: File, maxDepth: Int = 2): String {
    if (!root.exists()) {
        return "(missing)"
    }
    val rootPath = root.toPath()
    return Files.walk(rootPath, maxDepth)
        .use { paths ->
            paths
                .map { path ->
                    val relative = rootPath.relativize(path).toString().ifEmpty { "." }
                    val file = path.toFile()
                    val suffix = when {
                        file.isDirectory -> "/"
                        file.isFile -> ""
                        else -> " (?)"
                    }
                    "$relative$suffix"
                }
                .sorted()
                .toList()
                .joinToString(separator = "\n")
        }
}
