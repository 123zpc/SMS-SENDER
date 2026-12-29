package com.smsagent.script

data class ScriptPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val code: String,
)

object ScriptPresets {

    val all: List<ScriptPreset> = listOf(
        ScriptPreset(
            id = "generic_webhook",
            title = "通用 Webhook（JSON POST）",
            subtitle = "发送短信号码、正文、时间和来源",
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
            subtitle = "使用 utils.hmacSha256Base64 自动计算签名",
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
            subtitle = "发送 Markdown / 文本通知到企业微信群",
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
            title = "关键词过滤与正则提取",
            subtitle = "忽略广告短信，仅提取并转发匹配内容",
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
                  // 也可以直接返回请求对象，交由应用执行 HTTP 请求：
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
    )

    const val API_REFERENCE_DOC: String = """
入口函数（推荐）：
  function onSms(sms, ctx) { ... }
  也支持 handle / main 或直接顶层执行语句并返回结果。

短信对象 sms：
  sms.sender     发件人号码（字符串）
  sms.body       短信正文（字符串）
  sms.timestamp  接收时间戳（毫秒，数字）
  sms.time       格式化时间（yyyy-MM-dd HH:mm:ss）
  sms.source     来源标记（BROADCAST / OBSERVER / MANUAL / SCRIPT_TEST）

配置对象 config：
  config.apiUrl  Webhook 模板页保存的 URL 地址

HTTP 客户端 http（单次最多 5 次请求）：
  http.get(url, headers?)
  http.post(url, body?, headers?)        // body 为对象时自动按 JSON 发送
  http.put(url, body?, headers?)
  http.delete(url, headers?)
  http.postForm(url, formObj, headers?)  // application/x-www-form-urlencoded
  http.request({
    url, method, headers, query/params,
    json, form, body, contentType, timeoutMs
  })

  响应对象 res：
  res.ok / res.status / res.statusText / res.body / res.headers
  res.error / res.durationMs / res.simulated / res.json()

工具函数 utils：
  utils.urlEncode(str)
  utils.base64Encode(str) / utils.base64Decode(str)
  utils.hmacSha256Base64(secret, message)
  utils.hmacSha256Hex(secret, message)
  utils.sha256Hex(str) / utils.md5Hex(str)

日志：
  log(...args) 或 console.log / info / warn / error（最多保留 50 条）

返回值约定：
  1) 忽略短信：return false 或 return { skip: true, reason: "原因" }
  2) 声明式请求：return { url: "https://...", method: "POST", json: {...} }
     或直接返回 URL 字符串（自动 GET）
  3) 自定义结果：return { ok: true/false, message: "说明" }
  4) 若未返回值但调用过 http.*，以最后一次 HTTP 请求结果为准。

沙箱限制：
  - 基于 Mozilla Rhino 1.8.1（ES6 解释模式）
  - 禁止访问任意 Java 类与本地文件系统
  - JS CPU 上限 5 秒 / 100 万指令，单次 HTTP 超时 1–15 秒
  - 响应体最大读取 64 KB
""".trimIndent()
}
