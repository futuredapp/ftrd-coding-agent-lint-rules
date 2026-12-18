package app.futured.lint.detekt

val NESTED_FUNCTIONS_AND_CLASSES_CASES = listOf(
    CountingCase(
        title = "lambda in a variable",
        why = "A lambda is free, its content counts.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f() {
                val g = { a: Boolean -> if (a) 1 else 2 }
                println(g(true))
            }
        """,
    ),
    CountingCase(
        title = "anonymous function",
        why = "The same as the lambda above.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f() {
                val g = fun(a: Boolean): Int { return if (a) 1 else 2 }
                println(g(true))
            }
        """,
    ),
    CountingCase(
        title = "local function",
        why = "Naming a part is not a decision. Its content counts here and it gets no finding of its own.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(): Int {
                fun g(a: Boolean) = if (a) 1 else 2
                return g(true)
            }
        """,
    ),
    CountingCase(
        title = "local function in a local function",
        why = "All ifs count in f, once.",
        ours = "f 3",
        detekt = "f 5",
        code = """
            fun f(): Int {
                fun g(a: Boolean): Int {
                    fun h(b: Boolean) = if (b) 1 else 2
                    return if (a) h(a) else 3
                }
                return g(true)
            }
        """,
    ),
    CountingCase(
        title = "anonymous object",
        why = "A method in a class body is scored on its own.",
        ours = "go 1, f 1, go 2",
        detekt = "go 1, f 1",
        code = """
            interface Act {
                fun go(a: Boolean): Int
            }

            fun f(): Act = object : Act {
                override fun go(a: Boolean) = if (a) 1 else 2
            }
        """,
    ),
    CountingCase(
        title = "anonymous object in a property",
        why = "detekt never checks it.",
        ours = "f 1, f 2",
        detekt = "f 1",
        code = """
            interface Act {
                fun f(a: Boolean): Int
            }

            val act = object : Act {
                override fun f(a: Boolean) = if (a) 1 else 2
            }
        """,
    ),
    CountingCase(
        title = "local class",
        why = "The same rule as for anonymous objects: methods of any class body stand alone.",
        ours = "f 1, go 2",
        detekt = "f 3",
        code = """
            fun f(): Int {
                class Part {
                    fun go(a: Boolean) = if (a) 1 else 2
                }
                return Part().go(true)
            }
        """,
    ),
    CountingCase(
        title = "anonymous object in a method of an anonymous object",
        why = "Three functions, each with its own score.",
        ours = "go 1, f 1, go 2, go 3",
        detekt = "go 1, f 1",
        code = """
            interface Act {
                fun go(a: Boolean): Act?
            }

            fun f(): Act = object : Act {
                override fun go(a: Boolean): Act? {
                    if (a) return null
                    return object : Act {
                        override fun go(a: Boolean): Act? = if (a) this else if (!a) null else this
                    }
                }
            }
        """,
    ),
    CountingCase(
        title = "local function in a method of an anonymous object",
        why = "h counts in go, not in f.",
        ours = "go 1, f 1, go 2",
        detekt = "go 1, f 1",
        code = """
            interface Act {
                fun go(a: Boolean): Int
            }

            fun f(): Act = object : Act {
                override fun go(a: Boolean): Int {
                    fun h(b: Boolean) = if (b) 1 else 2
                    return h(a)
                }
            }
        """,
    ),
    CountingCase(
        title = "property and init of an anonymous object",
        why = "Nothing else scores them, so they count in the function around them. Same as detekt.",
        ours = "f 4",
        detekt = "f 4",
        code = """
            fun f(a: Boolean): Any = object {
                val b = if (a) 1 else 2
                val c: Int get() = if (a) 3 else 4

                init {
                    if (a) println(b)
                }
            }
        """,
    ),
    CountingCase(
        title = "complex object in a flat arm",
        why = "The method is scored on its own, so the arm stays flat.",
        ours = "go 1, f 2, go 2",
        detekt = "go 1, f 4",
        code = """
            interface Act {
                fun go(a: Boolean): Int
            }

            fun f(a: Int): Act? = when (a) {
                1 -> object : Act {
                    override fun go(a: Boolean) = if (a) 1 else 2
                }
                2 -> null
                else -> null
            }
        """,
    ),
    CountingCase(
        title = "anonymous function at top level",
        why = "Scored on its own as \"anonymous function\"; it has no name to print.",
        ours = "The anonymous function 2",
        detekt = "<no name provided> 2",
        code = """
            val f = fun(a: Boolean): Int { return if (a) 1 else 2 }
        """,
    ),
    CountingCase(
        title = "member and companion functions",
        why = "Each on its own.",
        ours = "f 2, g 2",
        detekt = "f 2, g 4",
        code = """
            class Box {
                fun f(a: Boolean) = if (a) 1 else 2

                companion object {
                    fun g(a: Int) = when (a) {
                        1 -> "x"
                        2 -> "y"
                        else -> "z"
                    }
                }
            }
        """,
    ),
    CountingCase(
        title = "class in a class",
        why = "Scored once.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            class Box {
                class Part {
                    fun f(a: Boolean) = if (a) 1 else 2
                }
            }
        """,
    ),
    CountingCase(
        title = "enum entry, local function in init and anonymous function in a property",
        why = "A method in an enum entry stands alone. The others count on their own, because no function is around them.",
        ours = "go 2, go 1, g 2, The anonymous function 2",
        detekt = "go 2, go 1, g 2, <no name provided> 2",
        code = """
            enum class Side {
                LEFT {
                    override fun go(a: Boolean) = if (a) 1 else 2
                },
                ;

                abstract fun go(a: Boolean): Int

                init {
                    fun g(a: Boolean) = if (a) 1 else 2
                    println(g(true))
                }

                val h = fun(a: Boolean) = if (a) 1 else 2
            }
        """,
    ),
)

val SIGNATURES_AND_OTHER_DECLARATIONS_CASES = listOf(
    CountingCase(
        title = "decision in a default value",
        why = "A default value runs as part of the call.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: Int?, b: Int = a ?: 0) = b
        """,
    ),
    CountingCase(
        title = "lambda default value",
        why = "Also in a lambda.",
        ours = "f 2",
        detekt = "f 2",
        code = """
            fun f(a: (Boolean) -> Int = { if (it) 1 else 2 }) = a(true)
        """,
    ),
    CountingCase(
        title = "extension, infix and operator functions",
        why = "All named functions are checked.",
        ours = "f 2, plus 2",
        detekt = "f 2, plus 2",
        code = """
            class Box(val a: Int)

            infix fun Box.f(b: Box) = if (a > b.a) a else b.a

            operator fun Box.plus(b: Box) = Box(if (a > 0) a + b.a else b.a)
        """,
    ),
    CountingCase(
        title = "suspend and generic functions",
        why = "Modifiers do not matter.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            suspend fun <T : Any> f(a: T?): T = a ?: error("none")
        """,
    ),
    CountingCase(
        title = "property accessors, constructors, init",
        why = "Not checked, the same as detekt.",
        ours = "",
        detekt = "",
        code = """
            class Box(a: Int?) {
                val b = a ?: 0
                val c: Int get() = if (b > 0) 1 else 2

                init {
                    if (b > 1) println(b)
                }

                constructor(a: Boolean) : this(if (a) 1 else 2)
            }
        """,
    ),
)

val COMBINATIONS_CASES = listOf(
    CountingCase(
        title = "guard, table and scope functions together",
        why = "Only the table costs.",
        ours = "f 2",
        detekt = "f 6",
        code = """
            fun f(a: Int?, b: StringBuilder): String {
                val c = a ?: return ""
                return b.apply {
                    append(when (c) {
                        1 -> "x"
                        2 -> "y"
                        else -> "z"
                    })
                }.toString()
            }
        """,
    ),
    CountingCase(
        title = "loop with a table and a jump",
        why = "loop 1, if 1, table 1.",
        ours = "f 4",
        detekt = "f 9",
        code = """
            fun f(a: List<Int?>): Int {
                var n = 0
                for (x in a) {
                    val y = x ?: continue
                    if (y > 99) break
                    n += when (y) {
                        1 -> 10
                        2 -> 20
                        else -> 0
                    }
                }
                return n
            }
        """,
    ),
    CountingCase(
        title = "table in an if branch in a ?.let",
        why = "?.let 1, if 1, && 1, table 1.",
        ours = "f 5",
        detekt = "f 7",
        code = """
            fun f(a: Int?, b: Boolean) = a?.let {
                if (b && it > 1) {
                    when (it) {
                        2 -> "x"
                        3 -> "y"
                        else -> "z"
                    }
                } else {
                    null
                }
            }
        """,
    ),
    CountingCase(
        title = "arm with a loop and a catch",
        why = "loop 1, catch 1, their arm 1, table 1.",
        ours = "f 5",
        detekt = "f 6",
        code = """
            fun f(a: Int, b: List<String>) {
                when (a) {
                    1 -> b.forEach {
                        try {
                            println(it.toInt())
                        } catch (e: NumberFormatException) {
                            println(0)
                        }
                    }
                    2 -> println(2)
                    3 -> println(3)
                }
            }
        """,
    ),
    CountingCase(
        title = "mapper with defaults",
        why = "Each ?: is a choice of value, so a long mapper stays costly.",
        ours = "f 4",
        detekt = "f 4",
        code = """
            class Raw(val a: String?, val b: String?, val c: Int?)

            fun f(a: Raw) = listOf(a.a ?: "", a.b ?: "", a.c ?: 0)
        """,
    ),
)

val THE_LIMIT_CASES = listOf(
    CountingCase(
        title = "score 14 passes",
        why = "14 is allowed.",
        ours = "f 14",
        detekt = "f 14",
        code = """
            fun f(a: Int) {
                if (a == 1) println(1)
                if (a == 2) println(2)
                if (a == 3) println(3)
                if (a == 4) println(4)
                if (a == 5) println(5)
                if (a == 6) println(6)
                if (a == 7) println(7)
                if (a == 8) println(8)
                if (a == 9) println(9)
                if (a == 10) println(10)
                if (a == 11) println(11)
                if (a == 12) println(12)
                if (a == 13) println(13)
            }
        """,
    ),
    CountingCase(
        title = "score 15 fails",
        why = "15 is the first finding.",
        ours = "f 15",
        detekt = "f 15",
        code = """
            fun f(a: Int) {
                if (a == 1) println(1)
                if (a == 2) println(2)
                if (a == 3) println(3)
                if (a == 4) println(4)
                if (a == 5) println(5)
                if (a == 6) println(6)
                if (a == 7) println(7)
                if (a == 8) println(8)
                if (a == 9) println(9)
                if (a == 10) println(10)
                if (a == 11) println(11)
                if (a == 12) println(12)
                if (a == 13) println(13)
                if (a == 14) println(14)
            }
        """,
    ),
    CountingCase(
        title = "score 14 made of every kind",
        why = "?: 1, ?.let 1, loop 2, if 3 with the guard, && 1, || 1, catch 1, when 3.",
        ours = "f 14",
        detekt = "f 13",
        code = """
            fun f(a: Int?, b: List<Int>, c: String?): Int {
                val d = a ?: 0
                c?.let { println(it) }
                for (x in b) if (x > 1 && x < 9 || x == 20) println(x)
                b.forEach { println(it) }
                try { println(d) } catch (e: IllegalStateException) { println(e) }
                when (d) {
                    1 -> return 1
                    2 -> if (b.isEmpty()) return 2
                    3 if b.size > 3 -> return 3
                }
                return d
            }
        """,
    ),
    CountingCase(
        title = "the same with one if more",
        why = "One more.",
        ours = "f 15",
        detekt = "f 14",
        code = """
            fun f(a: Int?, b: List<Int>, c: String?): Int {
                val d = a ?: 0
                c?.let { println(it) }
                for (x in b) if (x > 1 && x < 9 || x == 20) println(x)
                b.forEach { println(it) }
                try { println(d) } catch (e: IllegalStateException) { println(e) }
                when (d) {
                    1 -> return 1
                    2 -> if (b.isEmpty()) return 2
                    3 if b.size > 3 -> return 3
                }
                if (d > 5) println(d)
                return d
            }
        """,
    ),
    CountingCase(
        title = "allowedComplexity 2 reports 3",
        why = "The option is read.",
        ours = "f 3",
        detekt = "f 3",
        code = """
            fun f(a: Int) {
                if (a == 1) println(1)
                if (a == 2) println(2)
            }
        """,
    ),
    CountingCase(
        title = "allowedComplexity 3 allows 3",
        why = "The limit itself is allowed.",
        ours = "f 3",
        detekt = "f 3",
        code = """
            fun f(a: Int) {
                if (a == 1) println(1)
                if (a == 2) println(2)
            }
        """,
    ),
    CountingCase(
        title = "only the method over the limit is reported",
        why = "One finding, at go. f has none.",
        ours = "go 1, f 1, go 15",
        detekt = "go 1, f 1",
        code = """
            interface Act {
                fun go(a: Int)
            }

            fun f(): Act = object : Act {
                override fun go(a: Int) {
                    if (a == 1) println(1)
                    if (a == 2) println(2)
                    if (a == 3) println(3)
                    if (a == 4) println(4)
                    if (a == 5) println(5)
                    if (a == 6) println(6)
                    if (a == 7) println(7)
                    if (a == 8) println(8)
                    if (a == 9) println(9)
                    if (a == 10) println(10)
                    if (a == 11) println(11)
                    if (a == 12) println(12)
                    if (a == 13) println(13)
                    if (a == 14) println(14)
                }
            }
        """,
    ),
    CountingCase(
        title = "local function over the limit",
        why = "One finding, at f. g has none.",
        ours = "f 15",
        detekt = "f 16",
        code = """
            fun f(a: Int) {
                fun g() {
                    if (a == 1) println(1)
                    if (a == 2) println(2)
                    if (a == 3) println(3)
                    if (a == 4) println(4)
                    if (a == 5) println(5)
                    if (a == 6) println(6)
                    if (a == 7) println(7)
                    if (a == 8) println(8)
                    if (a == 9) println(9)
                    if (a == 10) println(10)
                    if (a == 11) println(11)
                    if (a == 12) println(12)
                    if (a == 13) println(13)
                    if (a == 14) println(14)
                }
                g()
            }
        """,
    ),
)
