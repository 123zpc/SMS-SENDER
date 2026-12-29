package com.smsagent.script

enum class PresetTone {
    ACCENT,
    EMERALD,
    AMBER,
}

data class ScriptPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String,
    val tags: List<String>,
    val tone: PresetTone,
    val code: String,
)

data class ScriptDocMember(
    val signature: String,
    val kind: String,
    val description: String,
)

data class ScriptDocSnippet(
    val title: String,
    val code: String,
    val insertable: Boolean = true,
)

data class ScriptDocSection(
    val title: String,
    val subtitle: String? = null,
    val highlightNote: String? = null,
    val members: List<ScriptDocMember> = emptyList(),
    val snippet: ScriptDocSnippet? = null,
)

data class ScriptDocTab(
    val label: String,
    val sections: List<ScriptDocSection>,
)

object ScriptPresets {

    val all: List<ScriptPreset> = listOf(
        ScriptPreset(
            id = "reuse_webhook_template",
            title = "过滤提取并复用 Webhook 模板",
            subtitle = "忽略营销短信、按需提取正文后，直接调用配置页保存的 Webhook 地址",
            category = "推荐 · 协作",
            tags = listOf("复用模板", "过滤忽略", "正则提取"),
            tone = PresetTone.EMERALD,
            code = """
                // 同时使用「脚本」与「Webhook 模板」的推荐写法：
                // 1. 先在「Webhook 模板」模式保存 Bark / 推送地址
                // 2. 切回「自定义脚本」模式，按需过滤、提取后调用 webhook.send()
                function onSms(sms, ctx) {
                  if (!webhook.configured) {
                    return { ok: false, message: "请先在 Webhook 模板页保存地址" };
                  }
                  if (sms.body.indexOf("退订") >= 0 && sms.body.indexOf("银行") < 0) {
                    return { skip: true, reason: "忽略营销短信" };
                  }

                  var amountMatch = sms.body.match(/(\d+(?:\.\d{1,2})?)\s*元/);
                  var title = amountMatch
                    ? ("账单提醒 ¥" + amountMatch[1])
                    : ("短信来自 " + sms.sender);

                  var res = webhook.send({
                    title: title,
                    body: sms.body + "\n发件人：" + sms.sender
                  });
                  log("复用模板状态：", res.status);
                  return { ok: res.ok, message: res.ok ? "模板转发成功" : (res.error || ("HTTP " + res.status)) };
                }
            """.trimIndent(),
        ),
        ScriptPreset(
            id = "generic_webhook",
            title = "通用 Webhook（JSON POST）",
            subtitle = "发送短信号码、正文、时间和来源到任意 HTTP 接口",
            category = "Webhook",
            tags = listOf("POST JSON", "自定义 Header"),
            tone = PresetTone.ACCENT,
            code = """
                // 通用 Webhook：可自行修改 url、请求头与 JSON 字段
                function onSms(sms, ctx) {
                  var url = "https://example.com/webhook";
                  var res = http.post(url, {
                    sender: sms.sender,
                    body: sms.body,
                    time: sms.time,
                    timestamp: sms.timestamp,
                    source: sms.source
                  }, {
                    "X-Token": "your-secret-token"
                  });
                  log("响应状态：", res.status, res.body);
                  return {
                    ok: res.ok,
                    message: res.ok ? ("HTTP " + res.status) : (res.error || ("HTTP " + res.status))
                  };
                }
            """.trimIndent(),
        ),
        ScriptPreset(
            id = "bark_json",
            title = "Bark 推送（POST JSON）",
            subtitle = "自定义标题、分组与图标，按需正则提取字段",
            category = "推送服务",
            tags = listOf("Bark", "POST JSON", "正则示例"),
            tone = PresetTone.ACCENT,
            code = """
                // 请将 url 中的设备 Key 替换为你的 Bark 地址
                function onSms(sms, ctx) {
                  var url = "https://api.day.app/你的Key";
                  // 示例：用户自行编写正则提取关心的内容
                  var match = sms.body.match(/(\d{4,8})/);
                  var title = match ? ("提取结果 " + match[1]) : ("短信来自 " + sms.sender);

                  var res = http.post(url, {
                    title: title,
                    body: sms.body + "\n来自：" + sms.sender + " (" + sms.time + ")",
                    group: "SMS"
                  });
                  log("Bark 响应：", res.status, res.body);
                  return { ok: res.ok, message: "Bark HTTP " + res.status };
                }
            """.trimIndent(),
        ),
        ScriptPreset(
            id = "feishu_bot",
            title = "飞书群机器人（Webhook）",
            subtitle = "向飞书自定义机器人发送文本消息",
            category = "群机器人",
            tags = listOf("飞书", "JSON 校验"),
            tone = PresetTone.ACCENT,
            code = """
                // 飞书自定义机器人：替换为你的 Webhook URL
                function onSms(sms, ctx) {
                  var url = "https://open.feishu.cn/open-apis/bot/v2/hook/你的HookId";
                  var text = "【新短信】\n发件人：" + sms.sender + "\n时间：" + sms.time + "\n正文：" + sms.body;
                  var res = http.post(url, {
                    msg_type: "text",
                    content: { text: text }
                  });
                  var data = res.json();
                  var ok = res.ok && (!data || data.code === 0 || data.StatusCode === 0);
                  log("飞书响应：", res.status, res.body);
                  return { ok: ok, message: ok ? "飞书推送成功" : ("飞书失败：" + res.body) };
                }
            """.trimIndent(),
        ),
        ScriptPreset(
            id = "dingtalk_bot",
            title = "钉钉群机器人（支持加签）",
            subtitle = "使用 utils.hmacSha256Base64 自动计算安全签名",
            category = "群机器人",
            tags = listOf("钉钉", "HMAC 加签"),
            tone = PresetTone.ACCENT,
            code = """
                // 钉钉自定义机器人：填写 access_token 与可选加签密钥 secret
                function onSms(sms, ctx) {
                  var token = "你的access_token";
                  var secret = ""; // 如开启加签请填入 SEC...
                  var url = "https://oapi.dingtalk.com/robot/send?access_token=" + token;
                  if (secret) {
                    var ts = String(Date.now());
                    var sign = utils.urlEncode(utils.hmacSha256Base64(secret, ts + "\n" + secret));
                    url += "&timestamp=" + ts + "&sign=" + sign;
                  }
                  var res = http.post(url, {
                    msgtype: "text",
                    text: {
                      content: "新短信\n发件人：" + sms.sender + "\n时间：" + sms.time + "\n内容：" + sms.body
                    }
                  });
                  var data = res.json();
                  var ok = res.ok && (!data || data.errcode === 0);
                  log("钉钉响应：", res.status, res.body);
                  return { ok: ok, message: ok ? "钉钉推送成功" : ("钉钉失败：" + res.body) };
                }
            """.trimIndent(),
        ),
        ScriptPreset(
            id = "wecom_bot",
            title = "企业微信机器人",
            subtitle = "发送文本通知到企业微信群",
            category = "群机器人",
            tags = listOf("企业微信", "POST JSON"),
            tone = PresetTone.ACCENT,
            code = """
                // 企业微信群机器人：替换为你的 key
                function onSms(sms, ctx) {
                  var url = "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=你的Key";
                  var res = http.post(url, {
                    msgtype: "text",
                    text: {
                      content: "发件人：" + sms.sender + "\n时间：" + sms.time + "\n" + sms.body
                    }
                  });
                  var data = res.json();
                  var ok = res.ok && (!data || data.errcode === 0);
                  log("企微响应：", res.status, res.body);
                  return { ok: ok, message: ok ? "企微推送成功" : ("企微失败：" + res.body) };
                }
            """.trimIndent(),
        ),
        ScriptPreset(
            id = "telegram_bot",
            title = "Telegram Bot",
            subtitle = "调用 sendMessage API 推送短信内容",
            category = "推送服务",
            tags = listOf("Telegram", "Bot API"),
            tone = PresetTone.ACCENT,
            code = """
                // Telegram Bot：填写 botToken 和 chatId
                function onSms(sms, ctx) {
                  var botToken = "你的BotToken";
                  var chatId = "你的ChatId";
                  var url = "https://api.telegram.org/bot" + botToken + "/sendMessage";
                  var res = http.post(url, {
                    chat_id: chatId,
                    text: "📩 " + sms.sender + "\n" + sms.body + "\n" + sms.time
                  });
                  log("Telegram 响应：", res.status, res.body);
                  return { ok: res.ok, message: "Telegram HTTP " + res.status };
                }
            """.trimIndent(),
        ),
        ScriptPreset(
            id = "filter_extract",
            title = "关键词过滤与声明式请求",
            subtitle = "忽略广告短信，仅提取金额与尾号并返回请求对象",
            category = "过滤提取",
            tags = listOf("声明式返回", "正则提取", "忽略过滤"),
            tone = PresetTone.AMBER,
            code = """
                // 示例：自行实现内容过滤与字段提取
                function onSms(sms, ctx) {
                  if (sms.body.indexOf("退订") >= 0 && sms.body.indexOf("银行") < 0) {
                    return { skip: true, reason: "忽略营销短信" };
                  }
                  var amountMatch = sms.body.match(/(\d+(?:\.\d{1,2})?)\s*元/);
                  var tailMatch = sms.body.match(/尾号\s*(\d{4})/);
                  if (!amountMatch) {
                    return { skip: true, reason: "未匹配到金额信息" };
                  }

                  log("提取金额：", amountMatch[1], "尾号：", tailMatch ? tailMatch[1] : "无");
                  // 直接返回请求对象，交由应用执行 HTTP 请求
                  return {
                    method: "POST",
                    url: "https://example.com/bill",
                    json: {
                      sender: sms.sender,
                      tail: tailMatch ? tailMatch[1] : "",
                      amount: amountMatch[1],
                      body: sms.body,
                      time: sms.time
                    }
                  };
                }
            """.trimIndent(),
        ),
        ScriptPreset(
            id = "sms_and_notification",
            title = "短信与应用通知分流转发",
            subtitle = "区分短信（含双卡卡槽）与第三方应用通知，分别构造标题并复用 Webhook",
            category = "分流转发",
            tags = listOf("双卡", "应用通知", "webhook.send"),
            tone = PresetTone.ACCENT,
            code = """
                // 可选：专门处理应用通知；不定义时也会回退调用 onSms(sms, ctx)
                function onNotification(msg, ctx) {
                  return webhook.send({
                    title: "[" + msg.appName + "] 通知",
                    body: msg.body
                  });
                }

                function onSms(sms, ctx) {
                  var simTag = sms.simLabel ? "[" + sms.simLabel + "] " : "";
                  var prefix = sms.type === "notification"
                    ? "[" + sms.appName + "] "
                    : simTag + "短信来自 ";
                  return webhook.send({
                    title: prefix + sms.sender,
                    body: sms.body
                  });
                }
            """.trimIndent(),
        ),
    )

    val docTabs: List<ScriptDocTab> = listOf(
        ScriptDocTab(
            label = "快速上手",
            sections = listOf(
                ScriptDocSection(
                    title = "与 Webhook 模板的关系",
                    highlightNote = "同时配置了「Webhook 模板」和「自定义脚本」时，系统采用二选一互斥策略，以配置页当前选中的模式为准（不会同时重复发两次）。\n\n若希望先用脚本过滤/提取内容，再复用模板页已保存的推送地址，请保持选中「自定义脚本」模式，并在脚本内调用 webhook.send()。",
                    snippet = ScriptDocSnippet(
                        title = "推荐：脚本过滤 + 复用 Webhook 模板",
                        code = """
                            function onSms(sms, ctx) {
                              if (sms.body.indexOf("退订") >= 0) {
                                return { skip: true, reason: "忽略营销短信" };
                              }
                              return webhook.send({ title: "新短信 " + sms.sender });
                            }
                        """.trimIndent(),
                    ),
                ),
                ScriptDocSection(
                    title = "入口函数",
                    subtitle = "收到应用通知时优先查找 onNotification，否则与短信一致按顺序查找 onSms / onMessage / handle / main，或顶层直接执行并返回。",
                    snippet = ScriptDocSnippet(
                        title = "标准入口签名",
                        code = """
                            function onSms(sms, ctx) {
                              // sms 为当前短信或应用通知，ctx 含 http / webhook / utils / config / log
                              return http.post(config.apiUrl, { body: sms.body });
                            }
                        """.trimIndent(),
                    ),
                ),
                ScriptDocSection(
                    title = "返回值约定",
                    members = listOf(
                        ScriptDocMember(
                            signature = "return false / { skip: true, reason }",
                            kind = "忽略",
                            description = "标记本条消息为「已忽略」，不计入未转发，也不触发失败重试。",
                        ),
                        ScriptDocMember(
                            signature = "return { url, method, json/form/body }",
                            kind = "声明式",
                            description = "由应用按该对象发起一次 HTTP 请求；直接返回 URL 字符串时会按 GET 发起。",
                        ),
                        ScriptDocMember(
                            signature = "return { ok: true/false, message }",
                            kind = "结果",
                            description = "自定义转发状态与摘要文案（适合自行检查接口业务错误码的场景）。",
                        ),
                        ScriptDocMember(
                            signature = "无返回值（已调用 http.* 或 webhook.send）",
                            kind = "默认",
                            description = "自动以最后一次网络请求的成功/失败状态作为最终转发结果。",
                        ),
                    ),
                ),
            ),
        ),
        ScriptDocTab(
            label = "对象与 API",
            sections = listOf(
                ScriptDocSection(
                    title = "sms · 当前短信 / 应用通知",
                    members = listOf(
                        ScriptDocMember("sms.type", "String", "事件类型：\"sms\"（短信）或 \"notification\"（应用通知）。"),
                        ScriptDocMember("sms.sender", "String", "发件人号码或应用名（缺失时为「未知号码」）。"),
                        ScriptDocMember("sms.body", "String", "短信或通知完整正文。"),
                        ScriptDocMember("sms.simSlot", "Number", "双卡卡槽序号（1 / 2，未知或通知为 0）。"),
                        ScriptDocMember("sms.simLabel", "String", "卡槽标签（\"卡1\" / \"卡2\"，未知或通知为空串）。"),
                        ScriptDocMember("sms.appName", "String", "应用通知来源名称（短信为空串）。"),
                        ScriptDocMember("sms.appPackage", "String", "应用通知来源包名（短信为空串）。"),
                        ScriptDocMember("sms.timestamp", "Number", "接收时间戳（毫秒）。"),
                        ScriptDocMember("sms.time", "String", "格式化时间（yyyy-MM-dd HH:mm:ss）。"),
                        ScriptDocMember("sms.source", "String", "触发来源：Broadcast / ContentObserver / Notification / Manual / RetryWorker / SCRIPT_TEST。"),
                    ),
                ),
                ScriptDocSection(
                    title = "webhook · 复用模板地址",
                    subtitle = "无需在脚本里硬编码推送地址，可直接复用「Webhook 模板」页保存的配置。",
                    members = listOf(
                        ScriptDocMember("webhook.template", "String", "Webhook 模板页保存的原始地址（只读）。"),
                        ScriptDocMember("webhook.configured", "Boolean", "是否已保存非空的 Webhook 模板地址。"),
                        ScriptDocMember("webhook.render(overrides?)", "String", "渲染并返回完整 URL；可传 { title, sender, body, time, sim } 覆盖任意字段。"),
                        ScriptDocMember("webhook.send(overrides?)", "Response", "按模板地址发起 GET 请求，支持额外传 headers / timeoutMs；计入 5 次请求上限与模拟运行。"),
                    ),
                    snippet = ScriptDocSnippet(
                        title = "覆盖字段并发送",
                        code = """
                            var res = webhook.send({
                              title: "提醒：" + sms.sender,
                              body: sms.body,
                              headers: { "X-From": "script" }
                            });
                        """.trimIndent(),
                    ),
                ),
                ScriptDocSection(
                    title = "config · 配置",
                    members = listOf(
                        ScriptDocMember("config.apiUrl", "String", "等价于 webhook.template，保留用于兼容已有脚本。"),
                    ),
                ),
                ScriptDocSection(
                    title = "http · 网络客户端",
                    subtitle = "单次脚本最多发起 5 次 HTTP 请求，响应对象 res 包含 ok / status / statusText / body / headers / error / durationMs / simulated / json()。",
                    members = listOf(
                        ScriptDocMember("http.get(url, headers?)", "Response", "发起 GET 请求。"),
                        ScriptDocMember("http.post(url, body?, headers?)", "Response", "发起 POST 请求；body 为对象时自动序列化为 JSON。"),
                        ScriptDocMember("http.put(url, body?, headers?)", "Response", "发起 PUT 请求。"),
                        ScriptDocMember("http.delete(url, headers?)", "Response", "发起 DELETE 请求。"),
                        ScriptDocMember("http.postForm(url, formObj, headers?)", "Response", "以 application/x-www-form-urlencoded 提交表单。"),
                        ScriptDocMember("http.request(options)", "Response", "完整配置：{ url, method, headers, query/params, json, form, body, contentType, timeoutMs }。"),
                    ),
                ),
                ScriptDocSection(
                    title = "utils · 编码与签名",
                    members = listOf(
                        ScriptDocMember("utils.urlEncode(str)", "String", "URL 百分号编码。"),
                        ScriptDocMember("utils.base64Encode / base64Decode", "String", "UTF-8 Base64 编解码。"),
                        ScriptDocMember("utils.hmacSha256Base64(secret, msg)", "String", "计算 HMAC-SHA256 并返回 Base64（钉钉/飞书加签常用）。"),
                        ScriptDocMember("utils.hmacSha256Hex(secret, msg)", "String", "计算 HMAC-SHA256 并返回小写十六进制。"),
                        ScriptDocMember("utils.sha256Hex / md5Hex(str)", "String", "计算 SHA-256 或 MD5 小写摘要。"),
                    ),
                ),
                ScriptDocSection(
                    title = "log / console · 调试输出",
                    members = listOf(
                        ScriptDocMember("log(...args)", "Unit", "记录调试日志（测试面板完整展示，正式转发最多写入前 10 条到运行日志）。"),
                        ScriptDocMember("console.log / info / warn / error", "Unit", "带级别前缀输出，单次脚本最多保留 50 条。"),
                    ),
                ),
            ),
        ),
        ScriptDocTab(
            label = "沙箱规范",
            sections = listOf(
                ScriptDocSection(
                    title = "运行环境与安全边界",
                    members = listOf(
                        ScriptDocMember("JS 引擎", "Rhino 1.8.1", "ES6 解释模式运行于独立后台线程，不依赖 WebView。"),
                        ScriptDocMember("隔离策略", "严格沙箱", "禁止访问任意 Java 类、系统 API 与本地文件系统。"),
                        ScriptDocMember("CPU 与指令限制", "5s / 100 万", "单次脚本 JS 计算超时或疑似死循环会被强制中止（E302）。"),
                        ScriptDocMember("递归栈深度", "128 层", "防止异常递归导致栈溢出（E307）。"),
                        ScriptDocMember("HTTP 配额与超时", "5 次 / 1–15s", "单次执行最多 5 次请求（E305）；默认超时 8s，可由 timeoutMs 指定。"),
                        ScriptDocMember("响应体上限", "64 KB", "超出部分自动截断，避免大图或异常响应占满内存。"),
                    ),
                ),
                ScriptDocSection(
                    title = "调试建议",
                    highlightNote = "1. 写完脚本后先点「模拟运行」，检查提取结果、webhook.send() 渲染后的完整 URL 和请求体，不会真正发出网络请求。\n2. 确认无误后再点「真实测试」，验证目标接口返回码与业务字段。\n3. 遇到失败可直接对照日志代码（E301–E308）与 README 排查表定位。",
                ),
            ),
        ),
    )
}
