package app.futured.lint.detekt.layout

import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * The agreed exception for use cases. A class whose only direct interface is a recognized use case contract
 * needs no interface region. Its `execute`, or `build` in Arkitekt, is instead the first of its functions, and the helpers follow.
 *
 * A second direct interface ends the exception, a superclass or a private helper does not.
 * It is for classes and objects that implement the contract. An interface that extends one is an ordinary interface.
 * The name of the class or of the function alone never qualifies, and neither does a type that does not resolve.
 */
internal object SingleInterfaceUseCase {

    private val ENTRY_POINTS = setOf("execute", "build")

    fun appliesTo(contracts: ClassContracts, useCases: UseCaseContracts): Boolean = contractOf(contracts, useCases) != null

    /** The function that must come first, or null when the exception does not apply or the class does not declare it. */
    fun entryPoint(contracts: ClassContracts, useCases: UseCaseContracts): KtNamedFunction? =
        contractOf(contracts, useCases)?.let { contract -> contracts.overridesOf(contract).find { it.name in ENTRY_POINTS } }

    private fun contractOf(contracts: ClassContracts, useCases: UseCaseContracts): DirectInterface? =
        contracts.interfaces.singleOrNull()
            ?.takeIf { contracts.isImplementation && contracts.isComplete && it.qualifiedName?.let(useCases::matches) == true }
}
