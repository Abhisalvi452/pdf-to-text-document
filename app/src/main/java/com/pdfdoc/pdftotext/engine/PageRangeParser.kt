package com.pdfdoc.pdftotext.engine

object PageRangeParser {
    fun parse(input: String, maxPage: Int): Result<List<Int>> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            return Result.success((1..maxPage).toList())
        }
        val selected = sortedSetOf<Int>()
        val parts = trimmed.split(",")
        for (raw in parts) {
            val token = raw.trim()
            if (token.isEmpty()) continue
            if (token.contains("-")) {
                val bounds = token.split("-").map { it.trim() }
                if (bounds.size != 2) {
                    return Result.failure(IllegalArgumentException("गलत रेंज: $token (उदाहरण: 1, 3, 5-8)"))
                }
                val start = bounds[0].toIntOrNull()
                val end = bounds[1].toIntOrNull()
                if (start == null || end == null || start < 1 || end < start || end > maxPage) {
                    return Result.failure(IllegalArgumentException("पेज रेंज 1 से $maxPage के बीच रखें: $token"))
                }
                for (p in start..end) selected.add(p)
            } else {
                val p = token.toIntOrNull()
                if (p == null || p < 1 || p > maxPage) {
                    return Result.failure(IllegalArgumentException("अमान्य पेज नंबर: $token (1-$maxPage)"))
                }
                selected.add(p)
            }
        }
        if (selected.isEmpty()) {
            return Result.failure(IllegalArgumentException("कम से कम 1 पेज चुनें।"))
        }
        return Result.success(selected.toList())
    }
}
