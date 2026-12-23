package app.futured.lint.detekt.layout

import org.jetbrains.kotlin.psi.KtClassInitializer
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFunction
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtSecondaryConstructor

/**
 * Names a declaration within its class or file, for a finding identity: `find(String)`, `String.trim()`, `state`, `companion object`.
 * It has the parameter types, so two overloads differ, and nothing a small edit changes, such as the body, annotations or KDoc.
 * detekt's own signature drops the parameters, so one baseline entry would hide every overload with the same return type.
 */
internal val KtDeclaration.label: String
    get() = when (this) {
        is KtNamedFunction -> callableName + parameterTypes
        is KtSecondaryConstructor -> "constructor$parameterTypes"
        is KtClassInitializer -> "init"
        is KtObjectDeclaration -> if (isCompanion()) "companion object" else name.orEmpty()
        else -> name.orEmpty()
    }

/** The name with its receiver as the code writes it, `String.trim`. To compare two functions use [overloadKey]. */
internal val KtNamedFunction.callableName: String
    get() = listOfNotNull(receiverTypeReference?.text?.singleSpaced(), name).joinToString(".")

private val KtFunction.parameterTypes: String
    get() = valueParameters.joinToString(prefix = "(", postfix = ")") { it.typeReference?.text.orEmpty().singleSpaced() }

private fun String.singleSpaced() = replace(Regex("\\s+"), " ")
