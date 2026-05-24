package com.example.webviewai

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    // ===== CẤU HÌNH =====
    private val API_KEY = "YOUR_CLAUDE_API_KEY_HERE" // 🔑 Thay API key của bạn
    private val DEFAULT_URL = "https://www.google.com"
    // ====================

    private lateinit var webView: WebView
    private lateinit var chatPanel: CardView
    private lateinit var recyclerView: RecyclerView
    private lateinit var editTextMessage: EditText
    private lateinit var btnSend: ImageButton
    private lateinit var btnScanPage: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var urlBar: EditText
    private lateinit var tvPageContext: TextView
    private lateinit var scanStatusBar: LinearLayout

    private val messages = mutableListOf<ChatMessage>()
    private lateinit var chatAdapter: ChatAdapter
    private val conversationHistory = mutableListOf<JSONObject>()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    private val coroutineScope = CoroutineScope(Dispatchers.Main + Job())

    private var isChatVisible = false
    private var currentPageContent = ""   // Nội dung trang hiện tại
    private var currentPageTitle = ""
    private var currentPageUrl = ""
    private var autoScanEnabled = true    // Tự động quét khi hỏi

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        initViews()
        setupWebView()
        setupChat()
        setupUrlBar()
    }

    private fun initViews() {
        webView        = findViewById(R.id.webView)
        chatPanel      = findViewById(R.id.chatPanel)
        recyclerView   = findViewById(R.id.recyclerViewMessages)
        editTextMessage= findViewById(R.id.editTextMessage)
        btnSend        = findViewById(R.id.btnSend)
        btnScanPage    = findViewById(R.id.btnScanPage)
        progressBar    = findViewById(R.id.progressBar)
        urlBar         = findViewById(R.id.urlBar)
        tvPageContext  = findViewById(R.id.tvPageContext)
        scanStatusBar  = findViewById(R.id.scanStatusBar)

        findViewById<ImageButton>(R.id.btnToggleChat).setOnClickListener { toggleChat() }

        // Nút quét thủ công
        btnScanPage.setOnClickListener {
            scanCurrentPage(manual = true)
        }

        // Toggle tự động quét
        findViewById<ImageButton>(R.id.btnAutoScan).setOnClickListener {
            autoScanEnabled = !autoScanEnabled
            val icon = if (autoScanEnabled) "🟢 Tự động: BẬT" else "🔴 Tự động: TẮT"
            Toast.makeText(this, icon, Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
        }

        // Inject JavaScript Interface để lấy nội dung trang
        webView.addJavascriptInterface(WebContentExtractor(), "AndroidBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                urlBar.setText(url)
                progressBar.visibility = View.GONE
                currentPageUrl = url ?: ""
                // Tự động quét khi trang load xong
                if (autoScanEnabled) {
                    scanCurrentPage(manual = false)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                currentPageTitle = title ?: ""
            }
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress < 100) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                } else {
                    progressBar.visibility = View.GONE
                }
            }
        }

        webView.loadUrl(DEFAULT_URL)
    }

    // JavaScript Interface — nhận nội dung từ trang web
    inner class WebContentExtractor {
        @JavascriptInterface
        fun receiveContent(content: String, title: String) {
            runOnUiThread {
                // Giới hạn 4000 ký tự để không vượt context
                currentPageContent = content.take(4000)
                currentPageTitle = title
                updateScanStatus("✅ Đã quét: $title")
                if (isChatVisible) {
                    tvPageContext.text = "📄 Trang: $title\n${content.take(120)}..."
                    tvPageContext.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun scanCurrentPage(manual: Boolean) {
        updateScanStatus("🔄 Đang quét trang...")
        // Inject JS để lấy toàn bộ text content của trang
        val js = """
            (function() {
                var body = document.body;
                if (!body) { AndroidBridge.receiveContent('Không có nội dung', document.title); return; }
                
                // Loại bỏ script, style, nav, footer
                var clone = body.cloneNode(true);
                var remove = clone.querySelectorAll('script,style,nav,footer,header,aside,[aria-hidden="true"]');
                remove.forEach(function(el){ el.remove(); });
                
                var text = clone.innerText || clone.textContent || '';
                // Làm sạch khoảng trắng dư
                text = text.replace(/\s{3,}/g, '\n\n').trim();
                
                AndroidBridge.receiveContent(text, document.title);
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)

        if (manual) {
            addBotMessage("🔍 Đã quét nội dung trang **\"$currentPageTitle\"**. Hỏi tôi bất cứ điều gì về trang này!")
        }
    }

    private fun updateScanStatus(text: String) {
        runOnUiThread {
            tvPageContext.text = text
        }
    }

    private fun setupUrlBar() {
        urlBar.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                var url = urlBar.text.toString().trim()
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    url = if (url.contains(".")) "https://$url"
                    else "https://www.google.com/search?q=${url.replace(" ", "+")}"
                }
                webView.loadUrl(url)
                true
            } else false
        }
    }

    private fun setupChat() {
        chatAdapter = ChatAdapter(messages)
        recyclerView.apply {
            layoutManager = LinearLayoutManager(this@MainActivity).apply { stackFromEnd = true }
            adapter = chatAdapter
        }

        btnSend.setOnClickListener { sendMessage() }
        editTextMessage.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { sendMessage(); true } else false
        }

        addBotMessage("Xin chào! 👋 Tôi là trợ lý AI phòng họp.\n\nTôi có thể:\n• 📄 Đọc & phân tích nội dung trang web\n• 💡 Hỗ trợ ra quyết định\n• 🔍 Tóm tắt tài liệu đang mở\n\nBấm **Quét trang** hoặc hỏi trực tiếp!")
    }

    private fun toggleChat() {
        isChatVisible = !isChatVisible
        chatPanel.visibility = if (isChatVisible) View.VISIBLE else View.GONE
        if (isChatVisible && currentPageContent.isNotEmpty()) {
            tvPageContext.text = "📄 $currentPageTitle\n${currentPageContent.take(120)}..."
            tvPageContext.visibility = View.VISIBLE
        }
    }

    private fun sendMessage() {
        val text = editTextMessage.text.toString().trim()
        if (text.isEmpty()) return
        editTextMessage.setText("")
        addUserMessage(text)

        // Nếu tự động quét, quét lại trước khi gửi
        if (autoScanEnabled && currentPageContent.isEmpty()) {
            scanCurrentPage(manual = false)
        }

        conversationHistory.add(JSONObject().apply {
            put("role", "user")
            put("content", text)
        })

        callClaudeAPI(text)
    }

    private fun callClaudeAPI(userMessage: String) {
        addBotMessage("⏳ Đang phân tích...")
        val loadingIndex = messages.size - 1

        coroutineScope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    val messagesArray = JSONArray()
                    conversationHistory.forEach { messagesArray.put(it) }

                    // System prompt với context trang web
                    val systemPrompt = buildSystemPrompt()

                    val bodyJson = JSONObject().apply {
                        put("model", "claude-sonnet-4-20250514")
                        put("max_tokens", 1024)
                        put("system", systemPrompt)
                        put("messages", messagesArray)
                    }.toString()

                    val request = Request.Builder()
                        .url("https://api.anthropic.com/v1/messages")
                        .post(bodyJson.toRequestBody("application/json".toMediaType()))
                        .addHeader("x-api-key", API_KEY)
                        .addHeader("anthropic-version", "2023-06-01")
                        .addHeader("content-type", "application/json")
                        .build()

                    httpClient.newCall(request).execute().use { resp -> resp.body?.string() ?: "" }
                }

                val json = JSONObject(response)
                val replyText = json.getJSONArray("content").getJSONObject(0).getString("text")

                messages[loadingIndex] = ChatMessage(replyText, false)
                chatAdapter.notifyItemChanged(loadingIndex)
                recyclerView.scrollToPosition(messages.size - 1)

                conversationHistory.add(JSONObject().apply {
                    put("role", "assistant")
                    put("content", replyText)
                })

            } catch (e: Exception) {
                messages[loadingIndex] = ChatMessage("❌ Lỗi: ${e.message}", false)
                chatAdapter.notifyItemChanged(loadingIndex)
            }
        }
    }

    private fun buildSystemPrompt(): String {
        val contextSection = if (currentPageContent.isNotEmpty()) {
            """
            
=== NỘI DUNG TRANG WEB ĐANG MỞ ===
Tiêu đề: $currentPageTitle
URL: $currentPageUrl

$currentPageContent
=== KẾT THÚC NỘI DUNG TRANG ===
"""
        } else {
            "\n[Chưa có nội dung trang web nào được quét]"
        }

        return """Bạn là trợ lý AI thông minh hỗ trợ ra quyết định trong phòng họp.

NHIỆM VỤ CHÍNH:
• Phân tích dữ liệu từ trang web đang mở để đưa ra nhận xét chính xác
• Tóm tắt thông tin quan trọng từ tài liệu/báo cáo
• Hỗ trợ ra quyết định dựa trên dữ liệu thực tế
• Trả lời ngắn gọn, súc tích, có cấu trúc rõ ràng

QUY TẮC:
• Luôn dựa vào nội dung trang web nếu có
• Nêu rõ khi thông tin đến từ trang web hay kiến thức chung
• Dùng bullet points cho danh sách
• Ưu tiên các điểm quan trọng nhất cho quyết định kinh doanh
• Trả lời bằng tiếng Việt
$contextSection"""
    }

    private fun addUserMessage(text: String) {
        messages.add(ChatMessage(text, true))
        chatAdapter.notifyItemInserted(messages.size - 1)
        recyclerView.scrollToPosition(messages.size - 1)
    }

    private fun addBotMessage(text: String) {
        messages.add(ChatMessage(text, false))
        chatAdapter.notifyItemInserted(messages.size - 1)
        recyclerView.scrollToPosition(messages.size - 1)
    }

    override fun onBackPressed() {
        if (isChatVisible) toggleChat()
        else if (webView.canGoBack()) webView.goBack()
        else super.onBackPressed()
    }

    override fun onDestroy() {
        super.onDestroy()
        coroutineScope.cancel()
    }
}
