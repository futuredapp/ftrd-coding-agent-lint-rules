/*
 * Copied from detekt 2.0.0-alpha.8, https://github.com/detekt/detekt/blob/v2.0.0-alpha.8/detekt-rules-style/src/main/kotlin/dev/detekt/rules/style/Junk.kt
 * Copyright 2016-2017 Artur Bosch & Contributors
 * Licensed under the Apache License, Version 2.0, see META-INF/licenses/detekt/LICENSE in src/main/resources and in the jar.
 *
 * Changed by Futured: the package and the file name, only the functions ReturnCount needs, and they are internal.
 */
package app.futured.lint.detekt

import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotatedExpression
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtSuperExpression
import org.jetbrains.kotlin.psi.psiUtil.anyDescendantOfType
import org.jetbrains.kotlin.psi.psiUtil.findDescendantOfType
import org.jetbrains.kotlin.psi.psiUtil.lastBlockStatementOrThis

internal inline fun <reified T : KtExpression> KtNamedFunction.yieldStatementsSkippingGuardClauses(): Sequence<KtExpression> =
    sequence {
        var firstNonGuardFound = false
        this@yieldStatementsSkippingGuardClauses.bodyBlockExpression?.statements?.forEach {
            if (firstNonGuardFound) {
                yield(it)
            } else {
                val statement = it.withoutAnnotations()
                if (!statement.isGuardClause<T>() &&
                    !statement.isSuperCall() &&
                    !statement.isLocalVariableDeclaration()
                ) {
                    firstNonGuardFound = true
                    yield(it)
                }
            }
        }
    }

/**
 * An annotated statement like `@Suppress("X") if (a) return` is wrapped in a [KtAnnotatedExpression].
 */
internal fun KtExpression.withoutAnnotations(): KtExpression = (this as? KtAnnotatedExpression)?.baseExpression ?: this

internal fun KtExpression.isSuperCall(): Boolean = (this as? KtDotQualifiedExpression)?.receiverExpression is KtSuperExpression

internal fun KtExpression.isLocalVariableDeclaration(): Boolean = this is KtProperty

internal inline fun <reified T : KtExpression> KtExpression.isGuardClause(): Boolean {
    val descendantExpr = this.findDescendantOfType<T>() ?: return false
    return this.isIfConditionGuardClause(descendantExpr) || this.isElvisOperatorGuardClause(descendantExpr)
}

internal fun <T : KtExpression> KtExpression.isIfConditionGuardClause(descendantExpr: T): Boolean {
    val ifExpr = this as? KtIfExpression ?: return false
    return ifExpr.`else` == null &&
        descendantExpr === ifExpr.then?.lastBlockStatementOrThis()
}

internal fun <T : KtExpression> KtExpression.isElvisOperatorGuardClause(descendantExpr: T): Boolean =
    this.anyDescendantOfType<KtBinaryExpression> { it.operationToken == KtTokens.ELVIS && it.right == descendantExpr }
