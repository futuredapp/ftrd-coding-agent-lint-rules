package app.futured.lint.detekt

val WHEN_WITH_A_SUBJECT_CASES = listOf(
    CountingCase(
        title = "empty when",
        why = "No arm, no decision.",
        ours = "f 1",
        detekt = "f 1",
        code = """
            fun f(a: Int) {
                when (a) {
                }
            }
        """,
    ),
    CountingCase(
        title = "only else",
        why = "else is free.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            fun f(a: Int) = when (a) {
                else -> a
            }
        """,
    ),
    CountingCase(
        title = "one arm and else",
        why = "The same as one if.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: Int) = when (a) {
                1 -> "x"
                else -> "y"
            }
        """,
    ),
    CountingCase(
        title = "two flat arms",
        why = "The table costs 1.",
        ours = "f 2",
        detekt = "f 4",
        code = """
            fun f(a: Int) = when (a) {
                1 -> "x"
                2 -> "y"
                else -> "z"
            }
        """,
    ),
    CountingCase(
        title = "table of 19 arms",
        why = "A flat table is one lookup.",
        ours = "f 2",
        detekt = "f 21",
        code = """
            fun f(a: Int) = when (a) {
                1 -> 1 * 2
                2 -> 2 * 2
                3 -> 3 * 2
                4 -> 4 * 2
                5 -> 5 * 2
                6 -> 6 * 2
                7 -> 7 * 2
                8 -> 8 * 2
                9 -> 9 * 2
                10 -> 10 * 2
                11 -> 11 * 2
                12 -> 12 * 2
                13 -> 13 * 2
                14 -> 14 * 2
                15 -> 15 * 2
                16 -> 16 * 2
                17 -> 17 * 2
                18 -> 18 * 2
                19 -> 19 * 2
                else -> 0
            }
        """,
    ),
    CountingCase(
        title = "table without else",
        why = "else plays no part in the price.",
        ours = "f 2",
        detekt = "f 4",
        code = """
            enum class Side { LEFT, RIGHT, TOP }

            fun f(a: Side) = when (a) {
                Side.LEFT -> 1
                Side.RIGHT -> 2
                Side.TOP -> 3
            }
        """,
    ),
    CountingCase(
        title = "when as a statement with blocks",
        why = "Braces do not matter.",
        ours = "f 2",
        detekt = "f 4",
        code = """
            fun f(a: Int) {
                when (a) {
                    1 -> {
                        println(1)
                        println(2)
                    }
                    2 -> {
                        println(3)
                    }
                    else -> {
                        println(4)
                    }
                }
            }
        """,
    ),
    CountingCase(
        title = "several conditions in one arm",
        why = "Commas are part of the table.",
        ours = "f 2",
        detekt = "f 5",
        code = """
            fun f(a: Int) = when (a) {
                1, 2, 3 -> "low"
                in 4..6, 9 -> "mid"
                !in 0..9 -> "out"
                else -> "?"
            }
        """,
    ),
    CountingCase(
        title = "is arms",
        why = "Type tests are part of the table.",
        ours = "f 2",
        detekt = "f 5",
        code = """
            fun f(a: Any) = when (a) {
                is Int -> "i"
                is String -> "s"
                !is Number -> "n"
                else -> "?"
            }
        """,
    ),
    CountingCase(
        title = "flat arms that return or throw",
        why = "Leaving is not deciding.",
        ours = "f 2",
        detekt = "f 4",
        code = """
            fun f(a: Int): String {
                when (a) {
                    1 -> return "x"
                    2 -> throw IllegalStateException("two")
                    3 -> error("three")
                }
                return "y"
            }
        """,
    ),
    CountingCase(
        title = "one arm with an if",
        why = "arm 1 costs 1 plus its if 1; the two flat arms cost 1 together.",
        ours = "f 4",
        detekt = "f 6",
        code = """
            fun f(a: Int, b: Boolean) = when (a) {
                1 -> if (b) "x" else "y"
                2 -> "z"
                3 -> "w"
                else -> "v"
            }
        """,
    ),
    CountingCase(
        title = "every arm with a decision",
        why = "3 arms, 3 ifs, no flat arm left, so no table point.",
        ours = "f 7",
        detekt = "f 8",
        code = """
            fun f(a: Int, b: Boolean) = when (a) {
                1 -> if (b) 1 else 2
                2 -> if (b) 3 else 4
                3 -> if (b) 5 else 6
                else -> 0
            }
        """,
    ),
    CountingCase(
        title = "one arm of two has a decision",
        why = "arm 1, if 1, table 1.",
        ours = "f 4",
        detekt = "f 5",
        code = """
            fun f(a: Int, b: Boolean) = when (a) {
                1 -> if (b) 1 else 2
                2 -> 3
                else -> 0
            }
        """,
    ),
    CountingCase(
        title = "only arm has a decision",
        why = "arm 1, if 1, no table point.",
        ours = "f 3",
        detekt = "f 4",
        code = """
            fun f(a: Int, b: Boolean) = when (a) {
                1 -> if (b) 1 else 2
                else -> 0
            }
        """,
    ),
    CountingCase(
        title = "decision only in else",
        why = "table 1, if 1. else stays free, its body does not.",
        ours = "f 3",
        detekt = "f 5",
        code = """
            fun f(a: Int, b: Boolean) = when (a) {
                1 -> 1
                2 -> 2
                else -> if (b) 3 else 4
            }
        """,
    ),
    CountingCase(
        title = "arm with a free scope function",
        why = "apply and also are free, so the arms are flat.",
        ours = "f 2",
        detekt = "f 6",
        code = """
            fun f(a: Int) = when (a) {
                1 -> StringBuilder().apply { append(1) }
                2 -> StringBuilder().also { println(it) }
                else -> StringBuilder()
            }
        """,
    ),
    CountingCase(
        title = "arm with ?: return",
        why = "A free guard leaves the arm flat.",
        ours = "f 2",
        detekt = "f 5",
        code = """
            fun f(a: Int, b: String?): Int = when (a) {
                1 -> (b ?: return 0).length
                2 -> 5
                else -> 6
            }
        """,
    ),
    CountingCase(
        title = "arm with ?: default",
        why = "2 arms, 2 ?:, table 1. The known cliff: a ?: in a flat arm adds 2.",
        ours = "f 6",
        detekt = "f 7",
        code = """
            fun f(a: Int, b: String?, c: String?) = when (a) {
                1 -> b ?: "x"
                2 -> c ?: "y"
                3 -> "z"
                else -> ""
            }
        """,
    ),
    CountingCase(
        title = "arm whose body is a flat when",
        why = "Inner table 1, so the arm costs 1, plus the outer table 1.",
        ours = "f 4",
        detekt = "f 8",
        code = """
            fun f(a: Int, b: Int) = when (a) {
                1 -> when (b) {
                    1 -> "a"
                    2 -> "b"
                    else -> "c"
                }
                2 -> "d"
                3 -> "e"
                else -> "f"
            }
        """,
    ),
    CountingCase(
        title = "three levels of flat whens",
        why = "Innermost table 1, middle arm 1, outer arm 1. No table point where no arm is flat.",
        ours = "f 4",
        detekt = "f 7",
        code = """
            fun f(a: Int, b: Int, c: Int) = when (a) {
                1 -> when (b) {
                    1 -> when (c) {
                        1 -> "a"
                        else -> "b"
                    }
                    else -> "c"
                }
                else -> "d"
            }
        """,
    ),
    CountingCase(
        title = "else whose body is a flat when",
        why = "Two tables.",
        ours = "f 3",
        detekt = "f 6",
        code = """
            fun f(a: Int, b: Int) = when (a) {
                1 -> "a"
                else -> when (b) {
                    1 -> "b"
                    2 -> "c"
                    else -> "d"
                }
            }
        """,
    ),
    CountingCase(
        title = "two tables in a row",
        why = "1 per when.",
        ours = "f 3",
        detekt = "f 5",
        code = """
            fun f(a: Int) {
                when (a) {
                    1 -> println(1)
                    2 -> println(2)
                }
                when (a) {
                    3 -> println(3)
                    4 -> println(4)
                }
            }
        """,
    ),
    CountingCase(
        title = "val subject",
        why = "A val subject is a subject.",
        ours = "f 2",
        detekt = "f 4",
        code = """
            fun f(a: String) = when (val n = a.length) {
                0 -> "empty"
                1 -> "one"
                else -> "${'$'}n"
            }
        """,
    ),
    CountingCase(
        title = "decision in a val subject",
        why = "?: 1, table 1. Counted once, not twice.",
        ours = "f 3",
        detekt = "f 5",
        code = """
            fun f(a: String?) = when (val n = a ?: "") {
                "" -> "empty"
                "x" -> "one"
                else -> n
            }
        """,
    ),
    CountingCase(
        title = "decision in the subject",
        why = "if 1, && 1, table 1.",
        ours = "f 4",
        detekt = "f 6",
        code = """
            fun f(a: Boolean, b: Boolean) = when (if (a && b) 1 else 2) {
                1 -> "x"
                2 -> "y"
                else -> "z"
            }
        """,
    ),
    CountingCase(
        title = "decision in an arm condition",
        why = "?: 1, its arm 1, table 1. An arm is flat only if its conditions are free too.",
        ours = "f 4",
        detekt = "f 6",
        code = """
            fun f(a: Int, b: Int?) = when (a) {
                b ?: 0 -> "x"
                1 -> "y"
                2 -> "z"
                else -> "w"
            }
        """,
    ),
    CountingCase(
        title = "a number as the subject",
        why = "Only true and false make an if-chain.",
        ours = "f 2",
        detekt = "f 4",
        code = """
            fun f(a: Int, b: Int) = when (0) {
                a -> "x"
                b -> "y"
                else -> "z"
            }
        """,
    ),
)

val WHEN_GUARDS_CASES = listOf(
    CountingCase(
        title = "one guard",
        why = "The guard is an if: guard 1, its arm 1, table 1.",
        ours = "f 4",
        detekt = "f 5",
        code = """
            fun f(a: Any, b: Boolean) = when (a) {
                is Int if b -> 1
                is String -> 2
                is Long -> 3
                else -> 4
            }
        """,
    ),
    CountingCase(
        title = "guard with &&",
        why = "guard 1, && 1, arm 1, table 1.",
        ours = "f 5",
        detekt = "f 5",
        code = """
            fun f(a: Any, b: Boolean, c: Boolean) = when (a) {
                is Int if b && c -> 1
                is String -> 2
                else -> 3
            }
        """,
    ),
    CountingCase(
        title = "guard in parentheses",
        why = "guard 1, arm 1.",
        ours = "f 3",
        detekt = "f 3",
        code = """
            fun f(a: Any, b: Boolean) = when (a) {
                is Int if (b) -> 1
                else -> 2
            }
        """,
    ),
    CountingCase(
        title = "else if guard",
        why = "table 1, guard 1. An else if arm is free like else, its guard is not.",
        ours = "f 3",
        detekt = "f 4",
        code = """
            fun f(a: Any, b: Boolean) = when (a) {
                is Int -> 1
                else if b -> 2
                else -> 3
            }
        """,
    ),
    CountingCase(
        title = "chain of else if guards",
        why = "The same as an if, else if chain.",
        ours = "f 4",
        detekt = "f 5",
        code = """
            fun f(a: Int) = when (a) {
                else if a > 9 -> 1
                else if a > 5 -> 2
                else if a > 3 -> 3
                else -> 4
            }
        """,
    ),
    CountingCase(
        title = "same test with an inner if",
        why = "The same as \"one guard\".",
        ours = "f 4",
        detekt = "f 6",
        code = """
            fun f(a: Any, b: Boolean) = when (a) {
                is Int -> if (b) 1 else 4
                is String -> 2
                is Long -> 3
                else -> 4
            }
        """,
    ),
    CountingCase(
        title = "same test without a subject",
        why = "2 arms, 1 &&. A guard can not be a cheaper spelling of this.",
        ours = "f 4",
        detekt = "f 5",
        code = """
            fun f(a: Any, b: Boolean) = when {
                a is Int && b -> 1
                a is String -> 2
                else -> 4
            }
        """,
    ),
    CountingCase(
        title = "16 guarded arms",
        why = "16 guards and 16 arms.",
        ours = "f 33",
        detekt = "f 18",
        code = """
            fun f(a: Int, b: Int) = when (a) {
                1 if b > 1 -> 1
                2 if b > 2 -> 2
                3 if b > 3 -> 3
                4 if b > 4 -> 4
                5 if b > 5 -> 5
                6 if b > 6 -> 6
                7 if b > 7 -> 7
                8 if b > 8 -> 8
                9 if b > 9 -> 9
                10 if b > 10 -> 10
                11 if b > 11 -> 11
                12 if b > 12 -> 12
                13 if b > 13 -> 13
                14 if b > 14 -> 14
                15 if b > 15 -> 15
                16 if b > 16 -> 16
                else -> 0
            }
        """,
    ),
)

val WHEN_WITHOUT_A_SUBJECT_CASES = listOf(
    CountingCase(
        title = "if-chain",
        why = "Each arm is a free condition to read, as an else if.",
        ours = "f 4",
        detekt = "f 5",
        code = """
            fun f(a: Int) = when {
                a < 1 -> "x"
                a < 2 -> "y"
                a < 3 -> "z"
                else -> "w"
            }
        """,
    ),
    CountingCase(
        title = "single arm",
        why = "The same as if.",
        ours = "f 2",
        detekt = "f 3",
        code = """
            fun f(a: Boolean) = when {
                a -> 1
                else -> 2
            }
        """,
    ),
    CountingCase(
        title = "only else, no subject",
        why = "else is free.",
        ours = "f 1",
        detekt = "f 2",
        code = """
            fun f() = when {
                else -> 1
            }
        """,
    ),
    CountingCase(
        title = "arms with operators",
        why = "2 arms, 1 &&, 1 ||.",
        ours = "f 5",
        detekt = "f 6",
        code = """
            fun f(a: Int, b: Int) = when {
                a < 1 && b < 1 -> 1
                a < 2 || b < 2 -> 2
                else -> 3
            }
        """,
    ),
    CountingCase(
        title = "arm body with a decision",
        why = "2 arms, 1 if. The arm is not charged twice.",
        ours = "f 4",
        detekt = "f 5",
        code = """
            fun f(a: Int, b: Boolean) = when {
                a < 1 -> if (b) 1 else 2
                a < 2 -> 3
                else -> 4
            }
        """,
    ),
    CountingCase(
        title = "when (true)",
        why = "A literal true or false as the subject is an if-chain in disguise.",
        ours = "f 4",
        detekt = "f 5",
        code = """
            fun f(a: Int) = when (true) {
                (a < 1) -> 1
                (a < 2) -> 2
                (a < 3) -> 3
                else -> 4
            }
        """,
    ),
    CountingCase(
        title = "when (false)",
        why = "As when (true).",
        ours = "f 3",
        detekt = "f 4",
        code = """
            fun f(a: Int) = when (false) {
                (a < 1) -> 1
                (a < 2) -> 2
                else -> 4
            }
        """,
    ),
    CountingCase(
        title = "table inside an if-chain",
        why = "2 arms, 1 inner table.",
        ours = "f 4",
        detekt = "f 7",
        code = """
            fun f(a: Int, b: Int) = when {
                a < 1 -> when (b) {
                    1 -> "x"
                    2 -> "y"
                    else -> "z"
                }
                a < 2 -> "v"
                else -> "w"
            }
        """,
    ),
    CountingCase(
        title = "if-chain inside a table",
        why = "2 inner arms, 1 outer arm, outer table 1.",
        ours = "f 5",
        detekt = "f 7",
        code = """
            fun f(a: Int, b: Int) = when (a) {
                1 -> when {
                    b < 1 -> "x"
                    b < 2 -> "y"
                    else -> "z"
                }
                2 -> "v"
                else -> "w"
            }
        """,
    ),
    CountingCase(
        title = "true in parentheses as the subject",
        why = "Still an if-chain.",
        ours = "f 3",
        detekt = "f 4",
        code = """
            fun f(a: Int) = when ((true)) {
                (a < 1) -> 1
                (a < 2) -> 2
                else -> 3
            }
        """,
    ),
)
