package com.aether.home.core.connectors

import java.net.URLDecoder

/**
 * Skill-Einrichtung vom Handy: Aether zeigt einen QR-Code mit einer Einmal-Adresse im Heimnetz,
 * das Handy öffnet ein schlichtes Formular. Hier: HTML erzeugen und die Antwort auswerten (ohne Android).
 */
object SetupForm {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Formular für alle Einstellungen eines Skills. Geheimnisse werden nie vorausgefüllt. */
    fun html(manifest: ConnectorManifest, current: (String) -> String, token: String): String = buildString {
        append("<!DOCTYPE html><html lang=\"de\"><head><meta charset=\"utf-8\">")
        append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>")
        append(esc(manifest.name)).append(" einrichten</title><style>")
        append("body{font-family:system-ui,sans-serif;background:#0d1117;color:#e6edf3;max-width:560px;margin:0 auto;padding:16px}")
        append("label{display:block;margin:14px 0 4px;font-weight:600}input,select,textarea{width:100%;box-sizing:border-box;padding:10px;")
        append("border-radius:8px;border:1px solid #30363d;background:#161b22;color:#e6edf3;font-size:16px}small{color:#8b949e}")
        append("button{margin-top:20px;width:100%;padding:14px;border:0;border-radius:10px;background:#6ea8fe;color:#0d1117;font-size:17px;font-weight:700}")
        append("</style></head><body><h2>").append(esc(manifest.name)).append(" einrichten</h2>")
        append("<p><small>Wird direkt an Aether in deinem WLAN geschickt. Leere Passwortfelder lassen den gespeicherten Wert unverändert.</small></p>")
        append("<form method=\"post\" action=\"/s/").append(esc(token)).append("\">")
        for (s in manifest.settings) {
            val id = "f_" + s.key
            append("<label for=\"").append(id).append("\">").append(esc(s.label)).append(if (s.required) " *" else "").append("</label>")
            val value = if (s.type == SettingType.SECRET) "" else current(s.key)
            when (s.type) {
                SettingType.CHOICE -> {
                    append("<select id=\"").append(id).append("\" name=\"").append(esc(s.key)).append("\">")
                    for (o in s.options) {
                        append("<option value=\"").append(esc(o.value)).append("\"").append(if (o.value == value) " selected" else "").append(">")
                        append(esc(o.label)).append("</option>")
                    }
                    append("</select>")
                }
                SettingType.BOOLEAN -> {
                    append("<select id=\"").append(id).append("\" name=\"").append(esc(s.key)).append("\">")
                    append("<option value=\"true\"").append(if (value != "false") " selected" else "").append(">An</option>")
                    append("<option value=\"false\"").append(if (value == "false") " selected" else "").append(">Aus</option></select>")
                }
                SettingType.TEXT -> if (s.key == "materials" || value.contains('\n')) {
                    append("<textarea id=\"").append(id).append("\" name=\"").append(esc(s.key)).append("\" rows=\"6\">").append(esc(value)).append("</textarea>")
                } else input(id, s, "text", value)
                SettingType.SECRET -> input(id, s, "password", value)
                SettingType.URL -> input(id, s, "url", value)
                SettingType.NUMBER -> input(id, s, "number", value)
                SettingType.PHONE -> input(id, s, "tel", value)
            }
            if (s.description.isNotBlank()) append("<small>").append(esc(s.description)).append("</small>")
        }
        append("<button type=\"submit\">Speichern</button></form></body></html>")
    }

    private fun StringBuilder.input(id: String, s: ConnectorSetting, type: String, value: String) {
        append("<input id=\"").append(id).append("\" name=\"").append(esc(s.key)).append("\" type=\"").append(type)
        append("\" value=\"").append(esc(value)).append("\" autocomplete=\"off\" autocapitalize=\"off\">")
    }

    /** Wertet `application/x-www-form-urlencoded` aus und behält nur bekannte Einstellungen. Leere Geheimnisse = unverändert. */
    fun parse(body: String, manifest: ConnectorManifest): Map<String, String> {
        val raw = body.split('&').filter { '=' in it }.associate {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        return manifest.settings.mapNotNull { s ->
            val v = raw[s.key]?.replace("\r\n", "\n")?.take(2000) ?: return@mapNotNull null
            when {
                s.type == SettingType.SECRET && v.isBlank() -> null
                s.type == SettingType.CHOICE && s.options.none { it.value == v } -> null
                s.type == SettingType.BOOLEAN && v != "true" && v != "false" -> null
                else -> s.key to v.trim()
            }
        }.toMap()
    }

    const val DONE_HTML = "<!DOCTYPE html><html lang=\"de\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">" +
        "<title>Gespeichert</title></head><body style=\"font-family:system-ui;background:#0d1117;color:#e6edf3;padding:24px\">" +
        "<h2>Gespeichert ✓</h2><p>Du kannst diese Seite schließen.</p></body></html>"
}
