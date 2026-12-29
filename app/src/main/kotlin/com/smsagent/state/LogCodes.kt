package com.smsagent.state

/**
 * Canonical structured log codes shown in in-app logs, forwarding failure details,
 * and script test reports. Documented 1:1 in README.md.
 */
object LogCodes {

    // 配置（C）
    const val CFG_API_SAVED = "C101"
    const val CFG_SCRIPT_SAVED = "C102"
    const val CFG_MODE_CHANGED = "C103"
    const val CFG_POINTER_SYNCED = "C104"
    const val CFG_BACKUP_IMPORTED = "C105"

    // 监听与保活（S）
    const val SVC_STARTED = "S101"
    const val SVC_OBSERVER_READY = "S102"
    const val SVC_STOPPED = "S103"
    const val SVC_TASK_REMOVED = "S104"
    const val SVC_TIMEOUT = "S105"
    const val SVC_RESTORED = "S106"
    const val SVC_WATCHDOG_FOUND = "S107"
    const val SVC_INBOX_SEEDED = "S108"
    const val SVC_INBOX_CALIBRATED = "S109"

    // 短信转发与脚本（F）
    const val SMS_RECEIVED = "F101"
    const val FORWARD_DEDUP = "F102"
    const val SMS_INBOX_FOUND = "F103"
    const val FORWARD_SUCCESS = "F200"
    const val SCRIPT_LOG = "F201"
    const val FORWARD_SKIPPED = "F204"

    // 失败补发（R）
    const val RETRY_SCHEDULED = "R101"
    const val RETRY_ATTEMPT = "R102"
    const val RETRY_UNFINISHED = "R103"
    const val RETRY_DONE = "R200"

    // 更新与备注（U）
    const val USER_NOTE = "U100"
    const val UPDATE_AVAILABLE = "U201"

    // 权限与配置错误（E1xx）
    const val ERR_NO_READ_SMS_PERM = "E101"
    const val ERR_INBOX_QUERY = "E102"
    const val ERR_API_UNCONFIGURED = "E103"
    const val ERR_INVALID_URL = "E104"
    const val ERR_SCRIPT_EMPTY = "E105"

    // 网络与接口错误（E2xx）
    const val ERR_NET_DNS = "E201"
    const val ERR_NET_TIMEOUT = "E202"
    const val ERR_NET_CONNECT = "E203"
    const val ERR_NET_SSL = "E204"
    const val ERR_NET_IO = "E205"
    const val ERR_HTTP_AUTH = "E210"
    const val ERR_HTTP_NOT_FOUND = "E211"
    const val ERR_HTTP_RATE_LIMIT = "E212"
    const val ERR_HTTP_CLIENT = "E213"
    const val ERR_HTTP_SERVER = "E214"

    // 自定义脚本错误（E3xx）
    const val ERR_SCRIPT_RUNTIME = "E301"
    const val ERR_SCRIPT_TIMEOUT = "E302"
    const val ERR_SCRIPT_NO_ACTION = "E303"
    const val ERR_SCRIPT_BAD_RETURN = "E304"
    const val ERR_SCRIPT_HTTP_LIMIT = "E305"
    const val ERR_SCRIPT_BAD_REQUEST = "E306"
    const val ERR_SCRIPT_STACK_OVERFLOW = "E307"
    const val ERR_SCRIPT_UNKNOWN = "E308"

    // 保活、调度与更新异常（E4xx）
    const val ERR_FOREGROUND_START = "E401"
    const val ERR_WATCHDOG = "E402"
    const val ERR_RETRY_WORKER = "E403"
    const val ERR_DISPATCH = "E404"
    const val ERR_UPDATE_CHECK = "E405"
}
