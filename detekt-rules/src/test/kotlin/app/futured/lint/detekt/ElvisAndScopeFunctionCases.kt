package app.futured.lint.detekt

val ELVIS_CASES = listOf(
    CountingCase(
        title = "elvis with a default",
        why = "A choice between two values.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: String?) = a ?: "x"
        """,
    ),
    CountingCase(
        title = "elvis chain",
        why = "Two choices.",
        ours = "f 3",
        detekt = "f 3",
        code = """
            fun f(a: String?, b: String?) = a ?: b ?: "x"
        """,
    ),
    CountingCase(
        title = "elvis return",
        why = "A guard: the main path goes straight on.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            fun f(a: String?): Int {
                val b = a ?: return 0
                return b.length
            }
        """,
    ),
    CountingCase(
        title = "elvis throw",
        why = "A guard.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            fun f(a: String?) = a ?: throw IllegalStateException("a")
        """,
    ),
    CountingCase(
        title = "elvis break and continue",
        why = "Only the loop.",
        ours = "f 2",
        detekt = "f 6",
        code = """
            fun f(a: List<String?>) {
                for (x in a) {
                    val y = x ?: continue
                    val z = y.toIntOrNull() ?: break
                    println(z)
                }
            }
        """,
    ),
    CountingCase(
        title = "elvis labelled return",
        why = "Only forEach.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: List<String?>) {
                a.forEach {
                    val b = it ?: return@forEach
                    println(b)
                }
            }
        """,
    ),
    CountingCase(
        title = "chain that ends in return",
        why = "a ?: b costs 1, the guard is free.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: String?, b: String?): Int {
                val c = a ?: b ?: return 0
                return c.length
            }
        """,
    ),
    CountingCase(
        title = "elvis return in parentheses",
        why = "Parentheses do not change the meaning.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            fun f(a: String?): Int {
                val b = a ?: (return 0)
                return b.length
            }
        """,
    ),
    CountingCase(
        title = "elvis return with a decision in its value",
        why = "The guard is free, the if is not.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: String?, b: Boolean): Int {
                val c = a ?: return if (b) 1 else 2
                return c.length
            }
        """,
    ),
    CountingCase(
        title = "elvis throw with an elvis in its message",
        why = "The inner ?: counts.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: String?, b: String?) = a ?: throw IllegalStateException(b ?: "none")
        """,
    ),
    CountingCase(
        title = "elvis error()",
        why = "error() is a throw by another name.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            fun f(a: String?) = a ?: error("no a")
        """,
    ),
    CountingCase(
        title = "elvis TODO()",
        why = "TODO() is a throw by another name.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            fun f(a: String?) = a ?: TODO("later")
        """,
    ),
    CountingCase(
        title = "elvis qualified error",
        why = "A call on a receiver is another function, so it is a default value.",
        ours = "error 1, f 2",
        detekt = "error 1, f 2",
        code = """
            class Log {
                fun error(a: String) = a
            }

            fun f(a: String?, log: Log) = a ?: log.error("no a")
        """,
    ),
    CountingCase(
        title = "elvis run that ends in return",
        why = "A guard with a line of work before it leaves.",
        ours = "f 1",
        detekt = "f 3",
        code = """
            fun f(a: String?): Int {
                val b = a ?: run {
                    println("none")
                    return 0
                }
                return b.length
            }
        """,
    ),
    CountingCase(
        title = "elvis run that ends in throw",
        why = "As above.",
        ours = "f 1",
        detekt = "f 3",
        code = """
            fun f(a: String?) = a ?: run {
                println("none")
                throw IllegalStateException("a")
            }
        """,
    ),
    CountingCase(
        title = "elvis run with a decision before return",
        why = "The guard is free, the if is not.",
        ours = "f 2",
        detekt = "f 4",
        code = """
            fun f(a: String?, b: Boolean): Int {
                val c = a ?: run {
                    if (b) println("none")
                    return 0
                }
                return c.length
            }
        """,
    ),
    CountingCase(
        title = "elvis run that gives a value",
        why = "A default value, not a guard.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: String?) = a ?: run {
                println("none")
                "x"
            }
        """,
    ),
    CountingCase(
        title = "elvis run with return@run",
        why = "return@run only gives the value of the block.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: String?) = a ?: run {
                println("none")
                return@run "x"
            }
        """,
    ),
    CountingCase(
        title = "elvis if with a return inside",
        why = "The right side can give a value, so it is not a guard.",
        ours = "f 3",
        detekt = "f 3",
        code = """
            fun f(a: String?, b: Boolean): Int {
                val c = a ?: if (b) return 0 else "x"
                return c.length
            }
        """,
    ),
    CountingCase(
        title = "18 guards in a row",
        why = "Accepted on purpose: it reads from top to bottom. LongMethod bounds it.",
        ours = "f 1",
        detekt = "f 19",
        code = """
            fun f(a: List<Int?>): Int {
                val v0 = a[0] ?: return 0
                val v1 = a[1] ?: return 1
                val v2 = a[2] ?: return 2
                val v3 = a[3] ?: return 3
                val v4 = a[4] ?: return 4
                val v5 = a[5] ?: return 5
                val v6 = a[6] ?: return 6
                val v7 = a[7] ?: return 7
                val v8 = a[8] ?: return 8
                val v9 = a[9] ?: return 9
                val v10 = a[10] ?: return 10
                val v11 = a[11] ?: return 11
                val v12 = a[12] ?: return 12
                val v13 = a[13] ?: return 13
                val v14 = a[14] ?: return 14
                val v15 = a[15] ?: return 15
                val v16 = a[16] ?: return 16
                val v17 = a[17] ?: return 17
                return v0 + v1 + v2 + v3 + v4 + v5 + v6 + v7 + v8 + v9 + v10 + v11 + v12 + v13 + v14 + v15 + v16 + v17
            }
        """,
    ),
    CountingCase(
        title = "elvis run with its lambda in parentheses",
        why = "The same guard.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            fun f(a: String?): Int {
                val b = a ?: run({ return 0 })
                return b.length
            }
        """,
    ),
    CountingCase(
        title = "elvis run with return@run in parentheses",
        why = "It still only gives the value of the block.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: String?) = a ?: run {
                (return@run "x")
            }
        """,
    ),
    CountingCase(
        title = "elvis run in run",
        why = "A guard, because the inner run always leaves.",
        ours = "f 1",
        detekt = "f 4",
        code = """
            fun f(a: String?): Int {
                val b = a ?: run {
                    run { return 0 }
                }
                return b.length
            }
        """,
    ),
    CountingCase(
        title = "elvis run with a labelled last statement",
        why = "The label changes nothing.",
        ours = "f 1",
        detekt = "f 3",
        code = """
            fun f(a: String?): Int {
                val b = a ?: run {
                    println("none")
                    last@ return 0
                }
                return b.length
            }
        """,
    ),
    CountingCase(
        title = "elvis run that leaves the loop call around it",
        why = "A guard: return@forEach goes to the next item.",
        ours = "f 2",
        detekt = "f 4",
        code = """
            fun f(a: List<String?>) {
                a.forEach {
                    val b = it ?: run { return@forEach }
                    println(b)
                }
            }
        """,
    ),
    CountingCase(
        title = "elvis run on a receiver",
        why = "A call on a receiver is another function, as with error().",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: String?, b: StringBuilder): Int {
                val c = a ?: b.run { return 0 }
                return c.length
            }
        """,
    ),
    CountingCase(
        title = "elvis call of a project function whose block leaves",
        why = "Only run is known to call its block.",
        ours = "f 2, maybe 1",
        detekt = "f 2, maybe 1",
        code = """
            fun f(a: String?): Int {
                val b = a ?: maybe { return 0 }
                return b.length
            }

            inline fun maybe(a: () -> String) = "x"
        """,
    ),
)

val SAFE_CALLS_AND_SCOPE_FUNCTIONS_CASES = listOf(
    CountingCase(
        title = "plain safe call",
        why = "No block to read. Same as detekt.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f(a: String?) = a?.trim()?.length
        """,
    ),
    CountingCase(
        title = "?.let",
        why = "A block that runs only when a is not null: an if.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: String?) = a?.let { it.length }
        """,
    ),
    CountingCase(
        title = "?.run, ?.also, ?.apply",
        why = "The same null check with other names for the receiver.",
        ours = "f 4",
        detekt = "f 4",
        code = """
            fun f(a: String?) {
                a?.run { println(length) }
                a?.also { println(it) }
                a?.apply { println(length) }
            }
        """,
    ),
    CountingCase(
        title = "?.use",
        why = "The same null check.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            import java.io.Closeable

            fun f(a: Closeable?) {
                a?.use { println(it) }
            }
        """,
    ),
    CountingCase(
        title = "?.let with ?: run",
        why = "?.let 1, ?: 1. The right side also runs when the block gives null, so there really are two choices.",
        ours = "f 3",
        detekt = "f 4",
        code = """
            fun f(a: String?) {
                a?.let { println(it) } ?: run { println("none") }
            }
        """,
    ),
    CountingCase(
        title = "same with if else",
        why = "The clearer spelling is also the cheaper one.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: String?) {
                if (a != null) println(a) else println("none")
            }
        """,
    ),
    CountingCase(
        title = "chained ?.let",
        why = "Two null checks with a block.",
        ours = "f 3",
        detekt = "f 3",
        code = """
            fun f(a: String?) = a?.let { it.toIntOrNull() }?.let { it + 1 }
        """,
    ),
    CountingCase(
        title = "plain scope functions",
        why = "They always run, once.",
        ours = "f 1",
        detekt = "f 7",
        code = """
            fun f(a: StringBuilder) {
                a.let { println(it) }
                a.run { println(length) }
                a.apply { append(1) }
                a.also { println(it) }
                with(a) { append(2) }
                run { println(3) }
            }
        """,
    ),
    CountingCase(
        title = "use",
        why = "Always runs, once.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            fun f(a: java.io.Reader) = a.use { it.read() }
        """,
    ),
    CountingCase(
        title = "this.apply",
        why = "Free with this too.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            class Box {
                fun f() = this.apply { println(1) }
            }
        """,
    ),
    CountingCase(
        title = "decision inside a free block",
        why = "The block is free, the if is not.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: StringBuilder, b: Boolean) = a.apply {
                if (b) append(1)
            }
        """,
    ),
    CountingCase(
        title = "function reference",
        why = "No block to read; the same as a plain safe call.",
        ours = "g 1, f 1",
        detekt = "g 1, f 1",
        code = """
            fun g(a: String) = a.length

            fun f(a: String?) = a?.let(::g)
        """,
    ),
    CountingCase(
        title = "lambda in parentheses",
        why = "A block is a block with or without parentheses.",
        ours = "f 2",
        detekt = "f 1",
        code = """
            fun f(a: String?) = a?.let({ it.length })
        """,
    ),
    CountingCase(
        title = "anonymous function as the block",
        why = "Also a block. The anonymous function adds nothing itself.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: String?) = a?.let(fun(x: String): Int { return x.length })
        """,
    ),
    CountingCase(
        title = "labelled lambda",
        why = "The label changes nothing.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: String?) = a?.let here@{ return@here it.length }
        """,
    ),
    CountingCase(
        title = "member named run",
        why = "Names decide, since there are no types. It is still a conditional block.",
        ours = "run 1, f 2",
        detekt = "run 1, f 2",
        code = """
            class Job {
                fun run(a: () -> Unit) = a()
            }

            fun f(a: Job?) {
                a?.run { println(1) }
            }
        """,
    ),
    CountingCase(
        title = "project function named use without a lambda",
        why = "No block.",
        ours = "use 1, f 1",
        detekt = "use 1, f 1",
        code = """
            fun use(a: Int) = a

            fun f(a: Int) = use(a)
        """,
    ),
    CountingCase(
        title = "takeIf, getOrElse, runCatching, fold",
        why = "Library calls whose name says what they do. Same as detekt.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f(a: Int) = runCatching { a }
                .getOrElse { 0 }
                .takeIf { it > 1 }
        """,
    ),
    CountingCase(
        title = "isNotNull and ifNull",
        why = "Not in the standard library, so they cost nothing.",
        ours = "ifNull 2, f 1",
        detekt = "ifNull 2, f 2",
        code = """
            fun <T> T?.ifNull(a: () -> Unit) { if (this == null) a() }

            fun f(a: String?) {
                a.ifNull { println(1) }
            }
        """,
    ),
    CountingCase(
        title = "scope function later in a safe call chain",
        why = "The let itself is called with a dot, so it always runs.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            fun f(a: String?) = a?.trim().let { println(it) }
        """,
    ),
    CountingCase(
        title = "?.takeIf and ?.map",
        why = "A filter or a step, not a scope function.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f(a: String?) = a?.takeIf { it.isNotEmpty() }?.map { it.code }
        """,
    ),
)
