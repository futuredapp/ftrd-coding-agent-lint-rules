package app.futured.lint.detekt.layout

import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtClassInitializer
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFunction
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.KtTypeParameterListOwner
import org.jetbrains.kotlin.psi.KtTypeReference

/**
 * Names a declaration within its class or file, for a finding identity: `find(String)`, `String.trim()`, `state`, `companion object`.
 * It has the parameter types and the type parameters, `<T : Number> add(vararg T)`, so two overloads differ,
 * and nothing a small edit changes, such as the body, annotations or KDoc.
 * detekt's own signature drops the parameters, so one baseline entry would hide every overload with the same return type.
 */
internal val KtDeclaration.label: String
    get() = when (this) {
        is KtNamedFunction -> generics + callableName + parameterTypes
        is KtSecondaryConstructor -> "constructor$parameterTypes"
        is KtClassInitializer -> "init"
        is KtObjectDeclaration -> if (isCompanion()) "companion object" else name.orEmpty()
        else -> name.orEmpty()
    }

/** The name with its receiver as the code writes it, `String.trim`. To compare two functions use [overloadKey]. */
internal val KtCallableDeclaration.callableName: String
    get() = listOfNotNull(receiverTypeReference?.text?.singleSpaced(), name).joinToString(".")

private val KtFunction.parameterTypes: String
    get() = valueParameters.joinToString(prefix = "(", postfix = ")") { parameter ->
        (if (parameter.isVarArg) "vararg " else "") + parameter.typeReference?.text.orEmpty().singleSpaced()
    }

/** The bounds of each type parameter, from the parameter itself and from `where`. */
internal val KtTypeParameterListOwner.boundsByTypeParameter: Map<String, List<KtTypeReference>>
    get() = typeParameters.associate { parameter ->
        val constraints = typeConstraints.filter { it.subjectTypeParameterName?.getReferencedName() == parameter.name }
        parameter.name.orEmpty() to listOfNotNull(parameter.extendsBound) + constraints.mapNotNull { it.boundTypeReference }
    }

/** `<T : Number & Comparable<T>, R> `, or nothing. */
private val KtNamedFunction.generics: String
    get() = boundsByTypeParameter.entries.joinToString { (name, bounds) ->
        name + if (bounds.isEmpty()) "" else bounds.joinToString(" & ", prefix = " : ") { it.text.singleSpaced() }
    }.let { if (it.isEmpty()) "" else "<$it> " }

private fun String.singleSpaced() = replace(Regex("\\s+"), " ")
