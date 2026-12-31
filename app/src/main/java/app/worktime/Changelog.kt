package app.worktime

/** Список изменений: «## версия», под ней строки с дефисом. Тот же файл попадает в описание релиза. */
object Changelog {
    data class Section(val version: String, val lines: List<String>)

    fun parse(text: String): List<Section> {
        val out = mutableListOf<Pair<String, MutableList<String>>>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.startsWith("## ")) out += line.removePrefix("## ").trim() to mutableListOf()
            else if (line.startsWith("- ")) out.lastOrNull()?.second?.add(line.removePrefix("- "))
        }
        return out.map { Section(it.first, it.second) }
    }

    /** Сравнение по числам: 1.10 новее, чем 1.9. */
    fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    /** Всё, что появилось после версии since. null: показать историю целиком. */
    fun format(text: String, since: String?): String {
        val s = parse(text).filter { since == null || compare(it.version, since) > 0 }
        return s.joinToString("\n\n") { section ->
            val body = section.lines.joinToString("\n") { "•  $it" }
            if (s.size == 1) body else "Версия ${section.version}\n$body"
        }
    }
}
