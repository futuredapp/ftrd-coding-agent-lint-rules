/*
 * Copied from https://github.com/detekt/detekt at tag v2.0.0-alpha.8:
 * - detekt-metrics/src/main/kotlin/dev/detekt/metrics/CyclomaticComplexity.kt
 *
 * Copyright 2016-2017 Artur Bosch & Contributors
 * Licensed under the Apache License, Version 2.0, see detekt-rules/src/main/resources/META-INF/licenses/detekt/LICENSE.
 *
 * Changed by Futured: the package, no @Suppress("TooManyFunctions"), and ktlint formatting.
 * It counts in another way than the original, see DecisionComplexMethod: `when`, `?:`, scope functions, jumps, local functions
 * and methods in a class body cost something else, the options are gone, and it keeps what it counted for the message.
 */
package app.futured.lint.detekt

import dev.detekt.api.DetektVisitor
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtBreakExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtContinueExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtLoopExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtPsiUtil
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtSafeQualifiedExpression
import org.jetbrains.kotlin.psi.KtThrowExpression
import org.jetbrains.kotlin.psi.KtTryExpression
import org.jetbrains.kotlin.psi.KtWhenEntry
import org.jetbrains.kotlin.psi.KtWhenExpression
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType

/**
 * Counts the complexity of one function, with the rules in the KDoc of [DecisionComplexMethod].
 */
class CyclomaticComplexity private constructor(
    private val function: KtNamedFunction,
) : DetektVisitor() {

    private val pointsByLabel = mutableMapOf<String, Int>()

    /** What added how many points, for example `if` to 3. Without the 1 for the function itself. */
    val points: Map<String, Int> get() = pointsByLabel

    var complexity: Int = 1
        private set

    private fun addPoint(label: String) {
        complexity++
        pointsByLabel.merge(label, 1, Int::plus)
    }

    override fun visitNamedFunction(function: KtNamedFunction) {
        if (function === this.function || !function.isInClassBody()) {
            super.visitNamedFunction(function)
        }
    }

    override fun visitBinaryExpression(expression: KtBinaryExpression) {
        when (expression.operationToken) {
            KtTokens.ANDAND -> addPoint("&&")
            KtTokens.OROR -> addPoint("||")
            KtTokens.ELVIS -> if (!expression.right.alwaysLeaves()) addPoint("?:")
        }
        super.visitBinaryExpression(expression)
    }

    override fun visitIfExpression(expression: KtIfExpression) {
        addPoint("if")
        super.visitIfExpression(expression)
    }

    override fun visitLoopExpression(loopExpression: KtLoopExpression) {
        addPoint("loop")
        super.visitLoopExpression(loopExpression)
    }

    /**
     * All flat arms of a table cost 1 together. Every other arm costs 1, and `else` costs nothing.
     * `elseKeyword` finds each `else`, because `isElse` is false for an `else` with a guard.
     */
    override fun visitWhenExpression(expression: KtWhenExpression) {
        expression.subjectExpression?.accept(this)

        val isTable = expression.isTable()
        var hasFlatArm = false
        expression.entries.forEach { arm ->
            val before = complexity
            arm.accept(this)
            val isFlat = complexity == before
            when {
                arm.elseKeyword != null -> Unit
                isTable && isFlat -> hasFlatArm = true
                else -> addPoint("when")
            }
        }
        if (hasFlatArm) addPoint("when")
    }

    override fun visitWhenEntry(jetWhenEntry: KtWhenEntry) {
        if (jetWhenEntry.guard != null) addPoint("if")
        super.visitWhenEntry(jetWhenEntry)
    }

    override fun visitTryExpression(expression: KtTryExpression) {
        repeat(expression.catchClauses.size) { addPoint("catch") }
        super.visitTryExpression(expression)
    }

    override fun visitCallExpression(expression: KtCallExpression) {
        if (expression.hasBlock()) {
            when (val name = expression.calledName()) {
                in LOOP_FUNCTIONS -> addPoint("loop")
                in SCOPE_FUNCTIONS -> if (expression.isAfterSafeCall()) addPoint("?.$name")
            }
        }
        super.visitCallExpression(expression)
    }

    companion object {

        private val LOOP_FUNCTIONS = setOf("forEach", "forEachIndexed", "repeat")
        private val SCOPE_FUNCTIONS = setOf("let", "run", "also", "apply", "use")

        fun calculate(function: KtNamedFunction): CyclomaticComplexity = CyclomaticComplexity(function).also { function.accept(it) }
    }
}

private val THROWING_FUNCTIONS = setOf("error", "TODO")

/** False for a local or anonymous function, which counts in the function around it. */
internal fun KtNamedFunction.hasOwnComplexity() = isInClassBody() || getStrictParentOfType<KtNamedFunction>() == null

private fun KtNamedFunction.isInClassBody() = parent is KtClassBody

/** `when (true)` is an `if`, `else if` chain in other words, so it is no table. */
private fun KtWhenExpression.isTable() =
    subjectExpression != null && !KtPsiUtil.isBooleanConstant(KtPsiUtil.deparenthesize(subjectExpression))

/** `valueArguments` and not `lambdaArguments`, because the second misses a lambda inside the parentheses. */
private fun KtCallExpression.hasBlock() = valueArguments.any { argument ->
    KtPsiUtil.deparenthesize(argument.getArgumentExpression()).let { it is KtLambdaExpression || it is KtNamedFunction }
}

/** The name without backticks. */
private fun KtCallExpression.calledName() = (calleeExpression as? KtNameReferenceExpression)?.getReferencedName()

private fun KtCallExpression.isAfterSafeCall() = (parent as? KtSafeQualifiedExpression)?.selectorExpression == this

/**
 * True when the right side of a `?:` can't give a value, so the `?:` is a guard and the main path goes straight on.
 * A call on a receiver, such as `log.error("")`, is another function, and it is no [KtCallExpression] here.
 */
private fun KtExpression?.alwaysLeaves(): Boolean =
    when (val expression = KtPsiUtil.deparenthesize(this)) {
        is KtReturnExpression, is KtThrowExpression, is KtBreakExpression, is KtContinueExpression -> true
        is KtCallExpression -> expression.calledName() in THROWING_FUNCTIONS || expression.isRunThatLeaves()
        else -> false
    }

private fun KtCallExpression.isRunThatLeaves(): Boolean {
    if (calledName() != "run") return false
    val block = KtPsiUtil.deparenthesize(valueArguments.singleOrNull()?.getArgumentExpression()) as? KtLambdaExpression
    val lastStatement = KtPsiUtil.deparenthesize(block?.bodyExpression?.statements?.lastOrNull())
    // `return@run` only gives the value of the block.
    return lastStatement.alwaysLeaves() && (lastStatement as? KtReturnExpression)?.getLabelName() != "run"
}
