/*
 * Copied from detekt 2.0.0-alpha.8, https://github.com/detekt/detekt/blob/v2.0.0-alpha.8/detekt-rules-style/src/main/kotlin/dev/detekt/rules/style/ReturnCount.kt
 * Copyright 2016-2017 Artur Bosch & Contributors
 * Licensed under the Apache License, Version 2.0, see META-INF/licenses/detekt/LICENSE in src/main/resources and in the jar.
 *
 * Changed by Futured: the package, the formatting, and no @ActiveByDefault, because config/config.yml switches the rule on.
 * excludeGuardClauses ignores early returns anywhere in the function body and in its loops, not only at its start,
 * and returns that leave a local accessor or constructor. It counts every other return, also where detekt skips it at the start
 * of the function: in the initializer of a local variable and after the first `?: return` in a loop.
 * The message says why and how to fix the finding.
 */
package app.futured.lint.detekt

import com.intellij.psi.PsiElement
import dev.detekt.api.Config
import dev.detekt.api.Configuration
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import dev.detekt.psi.pathGlobToRegex
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotatedExpression
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtContainerNodeForControlStructureBody
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtLabeledExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtLoopExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtWhenEntry
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType
import org.jetbrains.kotlin.psi.psiUtil.parents
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf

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
 *
 * With `excludeGuardClauses` an early return does not count. It is a `return` on the right of `?:`, or at the end of an `if`
 * without an `else`, in a statement directly in the function body or directly in a loop there.
 * A `return` in a branch of a `when`, a `try`, an `else`, a nested `if` or a nested loop counts, and so does one without a label
 * in a lambda. A `return` in an accessor or a constructor of a local object or class does not leave the function, so it doesn't count.
 *
 * ```
 * fun firstLabel(items: List<Item>?): String {
 *     log()
 *     if (items == null) return "" // does not count
 *     for (item in items) {
 *         val label = item.label ?: return "" // does not count
 *         if (label.isNotBlank()) return label // does not count
 *     }
 *     return "none" // counts
 * }
 * ```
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

    @Configuration("if true early returns directly in the function body, or directly in a loop there, should be ignored")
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
                            "which exceeds the limit of $max. $FIX" +
                            if (excludeGuardClauses) EARLY_RETURNS else "",
                    ),
                )
            }
        }
    }

    private fun shouldBeIgnored(function: KtNamedFunction) = function.name in excludedFunctions

    private fun countReturnStatements(function: KtNamedFunction): Int {
        fun KtReturnExpression.isExcluded(): Boolean =
            (excludeReturnFromLambda && isNamedReturnFromLambda()) ||
                (excludeLabeled && labeledExpression != null) ||
                (excludeGuardClauses && (!leaves(function) || isEarlyReturnOf(function)))

        val statements = function.bodyBlockExpression?.statements?.asSequence().orEmpty()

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

    private companion object {
        const val FIX = "Why: with many exits it is hard to see which path gives the result. " +
            "Fix: return one `when` or `if` expression, or split the function."
        const val EARLY_RETURNS = " An `if (…) return` without an `else` and a `?: return` are early returns: " +
            "directly in the function body or in a loop there they don't count."
    }
}

private operator fun Iterable<Regex>.contains(input: String?): Boolean = input != null && any { it.matches(input) }

/** False for a return in an accessor or a constructor of an object or a class declared inside [function]. */
private fun KtReturnExpression.leaves(function: KtNamedFunction): Boolean =
    parents.first { it is KtDeclarationWithBody && it !is KtFunctionLiteral } == function

private fun KtReturnExpression.isEarlyReturnOf(function: KtNamedFunction): Boolean =
    (elvisStatement() ?: ifStatement())?.isDirectlyIn(function) == true

/** The statement around this `?: return`. Null for any other return, and for one in a `when` branch, which may have no block. */
private fun KtReturnExpression.elvisStatement(): PsiElement? {
    val operand = withWrappers()
    val elvis = operand.parent as? KtBinaryExpression
    if (elvis?.operationToken != KtTokens.ELVIS || elvis.right != operand) return null
    return elvis.parentsWithSelf
        .first { it is KtWhenEntry || it.parent is KtBlockExpression || it.parent is KtContainerNodeForControlStructureBody }
        .takeUnless { it is KtWhenEntry }
}

/** The `if` without an `else` whose body ends in this return. */
private fun KtReturnExpression.ifStatement(): PsiElement? {
    val last = withWrappers()
    val block = last.parent as? KtBlockExpression
    if (block != null && block.statements.last() != last) return null
    val branch = (block?.withWrappers() ?: last).parent as? KtContainerNodeForControlStructureBody
    return (branch?.parent as? KtIfExpression)?.takeIf { it.`else` == null }?.withWrappers()
}

/** Whether this statement is in the body of [function], or in the body of a loop that is. */
private fun PsiElement.isDirectlyIn(function: KtNamedFunction): Boolean {
    val body = function.bodyBlockExpression
    val loopBody = ((parent as? KtBlockExpression)?.withWrappers() ?: this).parent as? KtContainerNodeForControlStructureBody
    return parent == body || (loopBody?.parent as? KtLoopExpression)?.withWrappers()?.parent == body
}

/** This expression with the annotations, labels and parentheses around it. */
private fun KtExpression.withWrappers(): PsiElement = parentsWithSelf.first {
    val outer = it.parent
    outer !is KtAnnotatedExpression && outer !is KtLabeledExpression && outer !is KtParenthesizedExpression
}
