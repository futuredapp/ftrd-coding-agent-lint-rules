package app.futured.lint.detekt

val BASE_AND_PLAIN_CONTROL_FLOW_CASES = listOf(
    CountingCase(
        title = "empty function",
        why = "The function itself is 1.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f() {}
        """,
    ),
    CountingCase(
        title = "expression body",
        why = "No decision.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f(a: Int) = a + 1
        """,
    ),
    CountingCase(
        title = "abstract function without a body",
        why = "Nothing to count, must not crash.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            interface Shape {
                fun f(a: Int): Int
            }
        """,
    ),
    CountingCase(
        title = "if without else",
        why = "One decision.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: Boolean) {
                if (a) println(1)
            }
        """,
    ),
    CountingCase(
        title = "if with else",
        why = "else is the other side of the same decision.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: Boolean) = if (a) 1 else 2
        """,
    ),
    CountingCase(
        title = "else-if chain",
        why = "Each else if is an if.",
        ours = "f 4",
        detekt = "f 4",
        code = """
            fun f(a: Int) = if (a == 1) "x" else if (a == 2) "y" else if (a == 3) "z" else "w"
        """,
    ),
    CountingCase(
        title = "nested ifs",
        why = "Depth adds nothing; NestedBlockDepth covers it.",
        ours = "f 4",
        detekt = "f 4",
        code = """
            fun f(a: Boolean, b: Boolean, c: Boolean) {
                if (a) {
                    if (b) {
                        if (c) println(1)
                    }
                }
            }
        """,
    ),
    CountingCase(
        title = "for, while and do while",
        why = "Three loops.",
        ours = "f 4",
        detekt = "f 4",
        code = """
            fun f(a: Int) {
                var i = a
                for (x in 1..3) println(x)
                while (i < 5) i++
                do i-- while (i > 0)
            }
        """,
    ),
    CountingCase(
        title = "infinite loop",
        why = "A loop costs 1 whatever its condition.",
        ours = "f 3",
        detekt = "f 3",
        code = """
            fun f(a: Int) {
                var i = a
                while (true) {
                    i++
                    if (i > 9) return
                }
            }
        """,
    ),
    CountingCase(
        title = "several catches and finally",
        why = "1 per catch. try and finally are free.",
        ours = "f 3",
        detekt = "f 3",
        code = """
            fun f(a: String): Int = try {
                a.toInt()
            } catch (e: NumberFormatException) {
                0
            } catch (e: IllegalStateException) {
                1
            } finally {
                println(a)
            }
        """,
    ),
    CountingCase(
        title = "try with only finally",
        why = "No branch to choose.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f() {
                try { println(1) } finally { println(2) }
            }
        """,
    ),
    CountingCase(
        title = "decision inside finally",
        why = "The body of finally is still visited.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: Boolean) {
                try { println(1) } finally { if (a) println(2) }
            }
        """,
    ),
    CountingCase(
        title = "decision inside catch",
        why = "catch 1, if 1.",
        ours = "f 3",
        detekt = "f 3",
        code = """
            fun f(a: String, b: Boolean) = try { a.toInt() } catch (e: NumberFormatException) { if (b) 0 else 1 }
        """,
    ),
    CountingCase(
        title = "if inside a string template",
        why = "Templates are visited.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: Boolean) = "is ${'$'}{if (a) "on" else "off"}"
        """,
    ),
)

val BOOLEAN_OPERATORS_CASES = listOf(
    CountingCase(
        title = "and, or",
        why = "if 1, && 1, || 1.",
        ours = "f 4",
        detekt = "f 4",
        code = """
            fun f(a: Boolean, b: Boolean, c: Boolean) = if (a && b || c) 1 else 2
        """,
    ),
    CountingCase(
        title = "long chain of one operator",
        why = "Each operator is a condition to test, also outside an if.",
        ours = "f 4",
        detekt = "f 4",
        code = """
            fun f(a: Boolean, b: Boolean, c: Boolean, d: Boolean) = a && b && c && d
        """,
    ),
    CountingCase(
        title = "not and parentheses",
        why = "Only || counts.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: Boolean, b: Boolean) = !(a || (b))
        """,
    ),
    CountingCase(
        title = "infix and/or",
        why = "Infix calls evaluate both sides, no branch. Same as detekt.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f(a: Boolean, b: Boolean) = a and b or a
        """,
    ),
    CountingCase(
        title = "comparison and safe cast",
        why = "No branch in the syntax tree.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f(a: Any) = (a as? String) == "x"
        """,
    ),
)

val JUMPS_CASES = listOf(
    CountingCase(
        title = "break",
        why = "loop 1, if 1. The if is the decision, not the jump.",
        ours = "f 3",
        detekt = "f 4",
        code = """
            fun f(a: List<Int>) {
                for (x in a) {
                    if (x > 3) break
                    println(x)
                }
            }
        """,
    ),
    CountingCase(
        title = "continue",
        why = "As break.",
        ours = "f 3",
        detekt = "f 4",
        code = """
            fun f(a: List<Int>) {
                for (x in a) {
                    if (x > 3) continue
                    println(x)
                }
            }
        """,
    ),
    CountingCase(
        title = "labelled break and continue",
        why = "2 loops, 2 ifs. Labels cost nothing.",
        ours = "f 5",
        detekt = "f 7",
        code = """
            fun f(a: List<Int>) {
                outer@ for (x in a) {
                    for (y in a) {
                        if (x == y) continue@outer
                        if (x > y) break@outer
                    }
                }
            }
        """,
    ),
    CountingCase(
        title = "break as a when arm",
        why = "loop 1, flat when 1. A jump does not make an arm costly.",
        ours = "f 3",
        detekt = "f 7",
        code = """
            fun f(a: List<Int>) {
                for (x in a) {
                    when (x) {
                        1 -> break
                        2 -> continue
                        else -> println(x)
                    }
                }
            }
        """,
    ),
    CountingCase(
        title = "if guard clause",
        why = "An if holds any condition, so it costs 1 even when it only returns.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: Int?): Int {
                if (a == null) return 0
                return a
            }
        """,
    ),
)

val LOOP_CALLS_CASES = listOf(
    CountingCase(
        title = "forEach",
        why = "A loop.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: List<Int>) {
                a.forEach { println(it) }
            }
        """,
    ),
    CountingCase(
        title = "?.forEach",
        why = "One point for the loop, none for the ?.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: List<Int>?) {
                a?.forEach { println(it) }
            }
        """,
    ),
    CountingCase(
        title = "forEachIndexed and repeat",
        why = "Loops too. detekt misses them.",
        ours = "f 3",
        detekt = "f 1",
        code = """
            fun f(a: List<Int>) {
                a.forEachIndexed { i, x -> println(i + x) }
                repeat(3) { println(it) }
            }
        """,
    ),
    CountingCase(
        title = "named argument",
        why = "The block is found wherever it is passed.",
        ours = "f 2",
        detekt = "f 1",
        code = """
            fun f(a: List<Int>) {
                a.forEach(action = { println(it) })
            }
        """,
    ),
    CountingCase(
        title = "forEach with a function reference",
        why = "No block to read. Same as detekt.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f(a: List<Int>) {
                a.forEach(::println)
            }
        """,
    ),
    CountingCase(
        title = "map, filter, onEach",
        why = "A pipeline is a list of steps, not a loop to follow. Same as detekt.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f(a: List<Int>) = a.map { it + 1 }.filter { it > 2 }.onEach { println(it) }
        """,
    ),
    CountingCase(
        title = "decision inside map",
        why = "Lambda bodies are visited.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: List<Int>) = a.map { if (it > 1) 1 else 2 }
        """,
    ),
    CountingCase(
        title = "quoted name",
        why = "Quotes do not change the name.",
        ours = "f 2",
        detekt = "f 1",
        code = """
            fun f(a: List<Int>) {
                a.`forEach` { println(it) }
            }
        """,
    ),
    CountingCase(
        title = "block that is not the first argument",
        why = "The count comes first in repeat, also with the lambda in parentheses.",
        ours = "f 2",
        detekt = "f 1",
        code = """
            fun f() {
                repeat(3, { println(it) })
            }
        """,
    ),
    CountingCase(
        title = "labelled block in parentheses",
        why = "The label changes nothing.",
        ours = "f 2",
        detekt = "f 1",
        code = """
            fun f(a: List<Int>) {
                a.forEach(here@{ return@here })
            }
        """,
    ),
)
