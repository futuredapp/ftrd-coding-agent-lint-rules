package app.futured.lint.detekt.layout

import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.symbols.KaClassKind
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaSymbolVisibility
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDelegatedSuperTypeEntry
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtSuperTypeCallEntry
import org.jetbrains.kotlin.psi.KtSuperTypeListEntry
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf

/**
 * An interface in the class header.
 * [label] is what its region is called: the resolved name with the enclosing types, without the package and type arguments.
 * [qualifiedName] is null when the type does not resolve. The label is then the name as the header writes it.
 */
internal class DirectInterface(
    val entry: KtSuperTypeListEntry,
    val qualifiedName: String?,
    val label: String,
)

/** Where an override comes from. */
internal sealed interface OverrideOwner {

    /** The first interface in the header that declares the function, itself or through its own supertypes. */
    class Interface(
        val contract: DirectInterface,
    ) : OverrideOwner

    /** No direct interface declares the function, only the superclass or `Any`. */
    data object Superclass : OverrideOwner

    /** A type that does not resolve may declare it, so nobody may guess. */
    data object Unknown : OverrideOwner
}

/**
 * The direct interfaces of a class in header order, and the owner of each override. The three layout rules share it.
 *
 * It works without type resolution too. In code that only iOS compiles, detekt runs without a classpath:
 * the Analysis API still answers there, and a type from outside the checked files is a [KaErrorType].
 * So each type tells by itself whether it is known, and an override that an unknown type may declare is [OverrideOwner.Unknown].
 */
internal class ClassContracts private constructor(
    /** False for an interface, which only extends its [interfaces]. */
    val isImplementation: Boolean,
    val interfaces: List<DirectInterface>,
    /** Whether [interfaces] are all direct interfaces, each with its [DirectInterface.qualifiedName]. */
    val isComplete: Boolean,
    private val overrides: Map<KtNamedFunction, Override>,
) {

    /** Null when [function] is no override. */
    fun ownerOf(function: KtNamedFunction): OverrideOwner? = overrides[function]?.owner

    /** The band by the resolved visibility, which an override without a modifier inherits. Null when it is unknown. */
    fun bandOf(function: KtNamedFunction): FunctionBand? {
        val override = overrides[function]
        return if (override == null) FunctionBand.of(function) else override.band
    }

    /** All overrides with this owner, in source order. */
    fun overridesOf(contract: DirectInterface): List<KtNamedFunction> =
        overrides.filterValues { (it.owner as? OverrideOwner.Interface)?.contract == contract }.keys.toList()

    /** The direct interface a region called [regionName] stands for. Null when there is none, or more than one, see [interfacesNamed]. */
    fun interfaceNamed(regionName: String): DirectInterface? = interfacesNamed(regionName).singleOrNull()

    /**
     * The direct interfaces that [regionName] fits: by the full name, or else by the label.
     * More than one means that the name is ambiguous, `Listener` for `one.Listener` and `two.Listener`. The full name tells them apart.
     * The label of an unresolved interface may lack its enclosing type, or a region may, so there one may end with the other.
     */
    fun interfacesNamed(regionName: String): List<DirectInterface> =
        interfaces.filter { it.qualifiedName == regionName && it.label != regionName }
            .ifEmpty { interfaces.filter { it.label == regionName } }
            .ifEmpty { interfaces.filter { it.qualifiedName == null && it.mayBeCalled(regionName) } }

    private fun DirectInterface.mayBeCalled(regionName: String) = regionName.endsWith(".$label") || label.endsWith(".$regionName")

    private class Override(
        val owner: OverrideOwner,
        val band: FunctionBand?,
    )

    /** One entry of the header, with its class when it resolves. */
    private class Supertype(
        val contract: DirectInterface?,
        val symbol: KaClassSymbol?,
        /** Whether it is, or may be, an interface with a declaration nobody can see. */
        val hidesDeclarations: Boolean,
    )

    companion object {

        fun of(klass: KtClassOrObject): ClassContracts {
            val functions = klass.declarations.filterIsInstance<KtNamedFunction>().filter { it.hasModifier(KtTokens.OVERRIDE_KEYWORD) }
            if (klass.superTypeListEntries.isEmpty()) {
                // Only `Any` is left, or `Enum`. Their open functions are public.
                val override = Override(OverrideOwner.Superclass, FunctionBand.PUBLIC)
                return ClassContracts(klass.isImplementation(), emptyList(), isComplete = true, functions.associateWith { override })
            }
            return analyzed(klass) {
                val supertypes = klass.superTypeListEntries.map { supertypeOf(it) }
                val interfaces = supertypes.mapNotNull { it.contract }
                ClassContracts(
                    klass.isImplementation(),
                    interfaces,
                    isComplete = supertypes.none { it.symbol == null && it.hidesDeclarations },
                    functions.associateWith { overrideOf(it, supertypes) },
                )
            }
        }

        private fun KtClassOrObject.isImplementation() = this !is KtClass || !isInterface()

        private fun KaSession.supertypeOf(entry: KtSuperTypeListEntry): Supertype {
            val type = entry.typeReference?.type?.fullyExpandedType as? KaClassType
            val symbol = type?.symbol as? KaClassSymbol
            if (type == null || symbol == null) {
                val contract = if (entry.isInterfaceBySyntax()) DirectInterface(entry, qualifiedName = null, entry.writtenName()) else null
                return Supertype(contract, symbol = null, hidesDeclarations = entry !is KtSuperTypeCallEntry)
            }
            if (symbol.classKind != KaClassKind.INTERFACE) return Supertype(contract = null, symbol, hidesDeclarations = false)
            val contract = DirectInterface(entry, type.classId.asFqNameString(), type.classId.relativeClassName.asString())
            return Supertype(contract, symbol, hidesDeclarations = type.allSupertypes.any { it.isUnresolved() })
        }

        private fun KaSession.overrideOf(function: KtNamedFunction, supertypes: List<Supertype>): Override {
            val symbol = function.symbol
            val interfaces = symbol.allOverriddenSymbols
                .mapNotNull { it.containingDeclaration as? KaClassSymbol }
                .toList()
            val declaring = interfaces.filter { it.classKind == KaClassKind.INTERFACE }
            val owner = supertypes.find { supertype ->
                val contract = supertype.symbol?.takeIf { supertype.contract != null }
                contract != null && declaring.any { it == contract || contract.isSubClassOf(it) }
            }
            val candidates = if (owner == null) supertypes else supertypes.takeWhile { it != owner }
            return when {
                interfaces.isEmpty() || candidates.any { it.hidesDeclarations } -> Override(OverrideOwner.Unknown, band = null)
                owner != null -> Override(OverrideOwner.Interface(checkNotNull(owner.contract)), symbol.visibility.toBand())
                else -> Override(OverrideOwner.Superclass, symbol.visibility.toBand())
            }
        }

        private fun KaType.isUnresolved(): Boolean = this is KaErrorType || this !is KaClassType

        private fun KaSymbolVisibility.toBand(): FunctionBand? = when (this) {
            KaSymbolVisibility.PUBLIC -> FunctionBand.PUBLIC

            KaSymbolVisibility.PROTECTED,
            KaSymbolVisibility.INTERNAL,
            KaSymbolVisibility.PACKAGE_PROTECTED,
            KaSymbolVisibility.PACKAGE_PRIVATE,
            -> FunctionBand.INTERNAL_OR_PROTECTED

            KaSymbolVisibility.PRIVATE -> FunctionBand.PRIVATE

            KaSymbolVisibility.LOCAL,
            KaSymbolVisibility.UNKNOWN,
            -> null
        }

        /**
         * A superclass has its constructor call in the header, `Base()`, so an entry without one is an interface.
         * Only a class whose secondary constructors call `super()`, or an expect declaration, may leave the call out.
         */
        private fun KtSuperTypeListEntry.isInterfaceBySyntax(): Boolean {
            val klass = parent?.parent as? KtClassOrObject
            return this is KtDelegatedSuperTypeEntry || (this !is KtSuperTypeCallEntry && klass?.mayLeaveOutSuperCall() != true)
        }

        private fun KtClassOrObject.mayLeaveOutSuperCall(): Boolean {
            val callsItElsewhere = primaryConstructor == null && secondaryConstructors.isNotEmpty()
            val isExpect = parentsWithSelf.any { it is KtClassOrObject && it.hasModifier(KtTokens.EXPECT_KEYWORD) }
            return isImplementation() && (callsItElsewhere || isExpect)
        }

        private fun KtSuperTypeListEntry.writtenName(): String =
            generateSequence(typeReference?.typeElement as? KtUserType) { it.qualifier }
                .mapNotNull { it.referencedName }
                .toList()
                .asReversed()
                .joinToString(".")
    }
}
