package app.glaud.local

/**
 * Turns the LaTeX that language models like to write into plain symbols, so `$\text{H}_2\text{O}$` shows as H₂O
 * everywhere, including in exported notes. Prices such as $5 are left alone.
 */
fun plainFormulas(text: String): String = MATH.replace(text) { match ->
    val inner = match.groupValues.drop(1).first { it.isNotEmpty() }
    if (looksLikeFormula(inner)) convert(inner) else match.value
}

private val MATH = Regex("""\$\$(.+?)\$\$|\$([^$\n]+?)\$|\\\((.+?)\\\)|\\\[(.+?)\\]""")
private val SINGLE_LETTER = Regex("\\s*[A-Za-z]\\s*")
private val SIGNED_NUMBER = Regex("[-+]?\\d+(?:\\.\\d+)?")
private val ACRONYM = Regex("[A-Z][A-Za-z0-9]{1,4}")
private val CHEMICAL_OR_ION = Regex("(?:[-+][A-Za-z][A-Za-z0-9()]*|[A-Za-z][A-Za-z0-9()]*[-+]|p(?:H|OH|K[ab]?))")
private val MATH_UNICODE = Regex("[α-ωΑ-ΩΔΣΩ∂∇∞∑∏∫°→←↔⇌⇒×·±≤≥≠≈∝∈≡≪≫√‡]")
private val ALGEBRAIC_OP = Regex("[+\\-*/=<>≤≥≠≈→⇌]")
private val ALGEBRAIC_EDGES = Regex("^[-+(=|A-Za-z0-9].*[A-Za-z0-9)|]$")
private val PROSE_WORD = Regex("\\b[a-z]{3,}\\b")

private fun looksLikeFormula(inner: String): Boolean {
    if (inner.any { it in "\\^_{" } || SINGLE_LETTER.matches(inner)) return true
    if (inner != inner.trim() || inner.isEmpty() || inner.length > 30 || ',' in inner) return false
    if (SIGNED_NUMBER.matches(inner) || ACRONYM.matches(inner) || CHEMICAL_OR_ION.matches(inner)) return true
    if (MATH_UNICODE.containsMatchIn(inner)) return true
    return ALGEBRAIC_OP.containsMatchIn(inner) && ALGEBRAIC_EDGES.matches(inner) && !PROSE_WORD.containsMatchIn(inner)
}

private val SYMBOLS = mapOf(
    "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε", "theta" to "θ", "lambda" to "λ",
    "mu" to "μ", "nu" to "ν", "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "phi" to "φ", "varphi" to "φ", "chi" to "χ",
    "psi" to "ψ", "omega" to "ω", "eta" to "η", "kappa" to "κ", "zeta" to "ζ", "Delta" to "Δ", "Gamma" to "Γ", "Theta" to "Θ", "Lambda" to "Λ", "Pi" to "Π",
    "Sigma" to "Σ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω", "partial" to "∂", "nabla" to "∇", "infty" to "∞", "sum" to "∑",
    "prod" to "∏", "int" to "∫", "degree" to "°", "circ" to "°",
)
private val OPERATORS = mapOf(
    "rightarrow" to "→", "to" to "→", "longrightarrow" to "→", "leftarrow" to "←", "leftrightarrow" to "↔", "rightleftharpoons" to "⇌",
    "Rightarrow" to "⇒", "times" to "×", "cdot" to "·", "pm" to "±", "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "ne" to "≠", "neq" to "≠",
    "approx" to "≈", "propto" to "∝", "in" to "∈", "equiv" to "≡", "ll" to "≪", "gg" to "≫",
)
private val RAISED = "0123456789+-=()ni".zip("⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿⁱ").toMap()
private val LOWERED = "0123456789+-=()aeox".zip("₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₒₓ").toMap()

private fun convert(latex: String): String {
    var s = latex
    val braces = "\\{([^{}]*)\\}"
    s = Regex("\\\\(?:text|mathrm|mathbf|mathit|textbf|textit|operatorname|ce)\\s*$braces").replace(s) { it.groupValues[1] }
    repeat(3) { // innermost first
        s = Regex("\\\\[dt]?frac\\s*$braces\\s*$braces").replace(s) { "${grouped(it.groupValues[1])}/${grouped(it.groupValues[2])}" }
        s = Regex("\\\\sqrt\\s*$braces").replace(s) { "√${grouped(it.groupValues[1])}" }
    }
    s = Regex("\\\\(?:left|right|quad|qquad|displaystyle)(?![A-Za-z])|\\\\[,;:! ]").replace(s, " ")
    s = Regex("\\\\([A-Za-z]+)(\\s*)").replace(s) { match ->
        val (name, space) = match.destructured
        SYMBOLS[name] ?: OPERATORS[name]?.let { it + space } ?: (name + space)
    }
    s = Regex("\\^(?:$braces|(.))").replace(s) { shifted(it, RAISED, "^") }
    s = Regex("_(?:$braces|(.))").replace(s) { shifted(it, LOWERED, "_") }
    return s.replace("\\%", "%").replace(Regex("[{}\\\\]"), "").replace(Regex(" {2,}"), " ").trim()
}

private fun grouped(text: String) = if (text.trim().length > 1 && text.any { it in " +-/" }) "($text)" else text.trim()

private fun shifted(match: MatchResult, letters: Map<Char, Char>, mark: String): String {
    val content = match.groupValues[1] + match.groupValues[2]
    return when {
        content == "°" -> content
        content.all { it in letters } -> content.map { letters.getValue(it) }.joinToString("")
        else -> mark + if (content.length > 1) "($content)" else content
    }
}
