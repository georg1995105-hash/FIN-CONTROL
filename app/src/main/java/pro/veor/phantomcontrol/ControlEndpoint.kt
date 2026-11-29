package pro.veor.phantomcontrol

import java.net.URI
import java.net.URL

/** Explicit HTTPS endpoint at the origin root or the dedicated PHANTOM CONTROL path. */
object ControlEndpoint {
    private const val publicPrefix = "/phantom-control"

    fun normalize(input: String): String {
        val uri = URI(input.trim())
        require(uri.scheme.equals("https", true) && uri.host != null) { "Требуется HTTPS-адрес." }
        require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
        require(uri.port == -1 || uri.port in 1..65535)
        val prefix = when (uri.rawPath) {
            null, "", "/" -> null
            publicPrefix, "$publicPrefix/" -> publicPrefix
            else -> throw IllegalArgumentException("Неверный путь сервера.")
        }
        return URI("https", null, uri.host, uri.port, prefix, null, null).toASCIIString()
    }
    fun url(origin: String, path: String): URL {
        require(path in setOf("/v1/status", "/v1/tasks", "/v1/session", "/v1/session/revoke", "/v1/tasks/cancel", "/v1/tasks/pause", "/v1/tasks/resume", "/v1/tasks/lookup", "/v1/tasks/events", "/v1/tasks/history",
            "/v1/autopilot", "/v1/autopilot/switch", "/v1/autopilot/events",
            "/v1/projects", "/v1/projects/history", "/v1/projects/decisions",
            "/v1/dialogs/list", "/v1/dialogs/messages", "/v1/dialogs/rename", "/v1/dialogs/archive",
            "/v1/projects/development", "/v1/projects/development/jobs",
            "/v1/updates/manifest", "/v1/updates/apk",
            "/v1/actions", "/v1/actions/save", "/v1/actions/delete",
            "/v1/actions/run", "/v1/actions/history", "/v1/actions/layout", "/v1/actions/result"))
        return URI(normalize(origin) + path).toURL()
    }
}
