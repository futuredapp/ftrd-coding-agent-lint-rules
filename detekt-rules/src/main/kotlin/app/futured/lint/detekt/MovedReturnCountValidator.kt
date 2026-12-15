package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.ConfigValidator
import dev.detekt.api.Notification
import dev.detekt.api.valueOrNull

/**
 * The team config switches detekt's `style > ReturnCount` off, because `futured > ReturnCount` replaces it.
 * detekt would silently ignore a project override left under `style`, so this fails the run and says where to move it.
 *
 * It sees the project config merged with the team `detekt.yml` and detekt's defaults, so [EXPECTED_VALUES] holds both:
 * `active` and `excludeGuardClauses` from the team, the rest from detekt. Any other value comes from the project.
 * An update of detekt that changes a default, or adds a key to the rule, must change them here too.
 */
class MovedReturnCountValidator : ConfigValidator {

    override val id: String = "MovedReturnCountValidator"

    override fun validate(config: Config): Collection<Notification> {
        val old = config.styleReturnCount() ?: return emptyList()
        return old.subConfigKeys()
            .filter { old.valueOrNull<Any>(it) != EXPECTED_VALUES[it] }
            .map { Notification("'style > ReturnCount > $it' is in the wrong place. $FIX", Notification.Level.Error) }
    }

    /** Null when the config holds a plain value there. detekt reports that itself, with a better message. */
    private fun Config.styleReturnCount(): Config? = try {
        subConfig("style").subConfig("ReturnCount")
    } catch (_: ClassCastException) {
        null
    }

    private companion object {
        val EXPECTED_VALUES = mapOf(
            "active" to false,
            "max" to 2,
            "excludedFunctions" to listOf("equals"),
            "excludeLabeled" to false,
            "excludeReturnFromLambda" to true,
            "excludeGuardClauses" to true,
        )
        const val FIX = "Why: `futured > ReturnCount` replaces detekt's rule. " +
            "Fix: move the setting to `futured: ReturnCount:` in config/lint-overrides.yml."
    }
}
