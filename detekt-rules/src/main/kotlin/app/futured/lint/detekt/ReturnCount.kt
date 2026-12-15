/*
 * Copied from detekt 2.0.0-alpha.8, https://github.com/detekt/detekt/blob/v2.0.0-alpha.8/detekt-rules-style/src/main/kotlin/dev/detekt/rules/style/ReturnCount.kt
 * Copyright 2016-2017 Artur Bosch & Contributors
 * Licensed under the Apache License, Version 2.0, see META-INF/licenses/detekt/LICENSE in src/main/resources and in the jar.
 *
 * Changed by Futured: the package, the formatting, and no @ActiveByDefault, because config/config.yml switches the rule on.
 */
package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.Configuration
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import dev.detekt.psi.pathGlobToRegex
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType

/**
 * Restrict the number of returns allowed in methods.
 *
 * Having many exit points in a function can be confusing and impacts readability of the
 * code.
 *
 * <noncompliant>
 * fun foo(i: Int): String {
 *     when (i) {
 *         1 -> return "one"
 *         2 -> return "two"
 *         else -> return "other"
 *     }
 * }
 * </noncompliant>
 *
 * <compliant>
 * fun foo(i: Int): String {
 *     return when (i) {
 *         1 -> "one"
 *         2 -> "two"
 *         else -> "other"
 *     }
 * }
 * </compliant>
 */
class ReturnCount(
    config: Config,
) : Rule(config, "Restrict the number of return statements in methods.") {

    @Configuration("define the maximum number of return statements allowed per function")
    private val max: Int by config(2)

    @Configuration(
        "Define a list of simple glob patterns for function names to be ignored by this check. " +
            "See the [simple glob syntax](https://detekt.dev/docs/next/introduction/glob-patterns#simple-patterns).",
    )
    private val excludedFunctions: List<Regex> by config(listOf("equals")) { it.map(String::pathGlobToRegex) }

    @Configuration("if labeled return statements should be ignored")
    private val excludeLabeled: Boolean by config(false)

    @Configuration("if labeled return from a lambda should be ignored")
    private val excludeReturnFromLambda: Boolean by config(true)

    @Configuration("if true guard clauses at the beginning of a method should be ignored")
    private val excludeGuardClauses: Boolean by config(false)

    override fun visitNamedFunction(function: KtNamedFunction) {
        super.visitNamedFunction(function)

        if (!shouldBeIgnored(function)) {
            val numberOfReturns = countReturnStatements(function)

            if (numberOfReturns > max) {
                report(
                    Finding(
                        Entity.atName(function),
                        "Function ${function.name} has $numberOfReturns return statements " +
                            "which exceeds the limit of $max.",
                    ),
                )
            }
        }
    }

    private fun shouldBeIgnored(function: KtNamedFunction) = function.name in excludedFunctions

    private fun countReturnStatements(function: KtNamedFunction): Int {
        fun KtReturnExpression.isExcluded(): Boolean =
            (excludeReturnFromLambda && isNamedReturnFromLambda()) ||
                (excludeLabeled && labeledExpression != null)

        val statements = if (excludeGuardClauses) {
            function.yieldStatementsSkippingGuardClauses<KtReturnExpression>()
        } else {
            function.bodyBlockExpression?.statements?.asSequence().orEmpty()
        }

        return statements.flatMap { it.collectDescendantsOfType<KtReturnExpression>().asSequence() }
            .filterNot { it.isExcluded() }
            .count { it.getParentOfType<KtNamedFunction>(true) == function }
    }

    private fun KtReturnExpression.isNamedReturnFromLambda(): Boolean {
        val label = this.labeledExpression
        if (label != null) {
            return this.getParentOfType<KtLambdaExpression>(true, KtNamedFunction::class.java) != null
        }
        return false
    }
}

private operator fun Iterable<Regex>.contains(input: String?): Boolean = input != null && any { it.matches(input) }
