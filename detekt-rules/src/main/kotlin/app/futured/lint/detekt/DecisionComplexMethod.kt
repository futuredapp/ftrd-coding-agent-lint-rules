/*
 * Copied from https://github.com/detekt/detekt at tag v2.0.0-alpha.8:
 * - detekt-rules-complexity/src/main/kotlin/dev/detekt/rules/complexity/CyclomaticComplexMethod.kt
 *
 * Copyright 2016-2017 Artur Bosch & Contributors
 * Licensed under the Apache License, Version 2.0, see detekt-rules/src/main/resources/META-INF/licenses/detekt/LICENSE.
 *
 * Changed by Futured: the package, the class name (it was CyclomaticComplexMethod), no @ActiveByDefault, and ktlint formatting.
 * It counts in another way than the original, checks the methods of anonymous objects and local classes too,
 * has one option instead of six, and its message lists what it counted.
 */
package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Configuration
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * Complex methods are hard to understand and read. It might not be obvious what side-effects a complex method has.
 * Prefer splitting up complex methods into smaller methods that are in turn easier to understand.
 * Smaller methods can also be named much clearer which leads to improved readability of the code.
 *
 * This rule is based on McCabe's Cyclomatic Complexity (MCC), which counts the paths through a function.
 * It counts the decisions a reader has to follow, so a plain lookup table costs as much as one `if`.
 * A function starts at 1, and each of these adds 1:
 *
 * - __Conditional statements__ - `if`, `else if`, and an `if` guard in a `when`
 * - __Loops__ - `for`, `while`, `do-while`, and `forEach`, `forEachIndexed` and `repeat` with a block
 * - __Operators__ - `&&`, `||`, and `?:` when its right side can give a value
 * - __Exceptions__ - `catch`
 * - __Scope functions after `?.`__ - `let`, `run`, `also`, `apply` and `use` with a block, because the block runs only for a value
 * - __`when` with a subject__ - 1 for all plain arms together, and 1 for each arm that holds something from this list
 * - __`when` without a subject__, or with `true` or `false` as the subject - 1 for each arm, as in an `if`, `else if` chain
 *
 * Everything else is free, but what is inside it still counts:
 * `else`, also in a `when`, `try`, `finally`, `break`, `continue`, `return`, `throw`, a plain `?.`, scope functions without `?.`,
 * lambdas, local functions, and a `?:` guard, which always leaves: `?: return`, `?: throw`, `?: error("")` or a `?: run { }` that ends so.
 *
 * The rule checks every function in a class body, also in an anonymous object or a local class, and every top-level function.
 * A local or anonymous function counts in the function around it.
 * Property accessors, constructors and `init` blocks are not checked.
 *
 * There are no types here, so names decide: a project function named `run` counts as the one from the standard library.
 */
class DecisionComplexMethod(
    config: Config,
) : Rule(config, "The function takes too many decisions. Split it by meaning.") {

    @Configuration("The highest complexity a function may have.")
    private val allowedComplexity: Int by config(defaultValue = 14)

    override fun visitNamedFunction(function: KtNamedFunction) {
        if (function.hasOwnComplexity()) {
            check(function)
        }
        super.visitNamedFunction(function)
    }

    private fun check(function: KtNamedFunction) {
        val result = CyclomaticComplexity.calculate(function)

        if (result.complexity > allowedComplexity) {
            report(
                Finding(
                    Entity.atName(function),
                    "${function.name ?: "The anonymous function"} has complexity ${result.complexity}, " +
                        "the limit is $allowedComplexity: ${result.describePoints()}. $WHY $FIX",
                ),
            )
        }
    }

    /** The base point is in the list too, so the numbers add up to the complexity. */
    private fun CyclomaticComplexity.describePoints(): String {
        val highestFirst = points.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        return highestFirst.joinToString(separator = "") { (label, count) -> "$count $label, " } + "1 for the function itself"
    }

    private companion object {
        const val WHY = "Why: every point is one more path to follow when reading and to cover with a test."
        const val FIX = "Fix: move a group of these decisions into a function with a telling name, " +
            "or turn conditions on one value into a `when (value)` table, whose plain arms cost 1 together."
    }
}
