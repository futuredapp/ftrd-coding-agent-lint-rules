package app.futured.lint.detekt

/** Which parts of the order [ClassMemberOrder] checks. Only this class and [Overloads] say what a part that is off means. */
internal class LayoutChecks(
    val initialization: Boolean = true,
    val functionOrder: Boolean = true,
    val typePlacement: Boolean = true,
    val overloads: Boolean = true,
    val useCaseEntryPoint: Boolean = true,
) {
    /** Why a member has to be on the other side of another one. It names no order that is off. */
    val whyOrder: String
        get() {
            val order = when {
                functionOrder && initialization -> "from its state through its entry points to its details"
                functionOrder -> "from its entry points to its details"
                initialization && typePlacement -> "from its state through its functions to its nested types"
                initialization -> "from its state to its functions"
                else -> "from its functions to its nested types"
            }
            return "Why: a class reads $order, so a reader misses a member that is out of this order."
        }

    /** Why a region holds functions of one section only. */
    val whyOneSection: String
        get() = if (functionOrder) {
            "Why: a region counts as one block in the order of the class, so it can't hold two of its sections."
        } else {
            "Why: a region is one group for one kind of caller, so a reader does not expect functions of another visibility in it."
        }

    /** Whether the members of [section] have no place, so that they count neither as wrong nor as a mark for others. */
    fun ignores(section: Section): Boolean = when (section) {
        Section.INITIALIZATION, Section.CONSTRUCTORS -> !initialization
        Section.NESTED_TYPES, Section.COMPANION -> !typePlacement
        else -> false
    }

    /**
     * The section whose place the members of [section] have. Without an order of the functions all share the one of the interfaces,
     * where the overrides outside a region stand too. The entry point of a use case has a switch of its own and stays before them.
     */
    fun placeOf(section: Section): Section =
        if (!functionOrder && section in Section.PUBLIC..Section.PRIVATE) Section.INTERFACES else section
}
