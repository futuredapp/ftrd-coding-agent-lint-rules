package app.futured.lint.detekt

import dev.detekt.api.Config
import dev.detekt.api.ConfigValidator
import dev.detekt.api.Notification
import dev.detekt.api.valueOrNull
import dev.detekt.core.config.YamlConfig
import dev.detekt.test.TestConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.io.Reader
import java.util.ServiceLoader

class MovedReturnCountValidatorTest {

    @Test
    fun `allows the team config merged with detekt's defaults`() {
        assertThat(validate(teamValues())).isEmpty()
    }

    @Test
    fun `allows a config without the rule`() {
        assertThat(validator.validate(Config.empty)).isEmpty()
    }

    @Test
    fun `reports each setting a project left under style`() {
        val overrides = mapOf(
            "active" to true,
            "max" to 3,
            "excludedFunctions" to listOf("parse*"),
            "excludeLabeled" to true,
            "excludeReturnFromLambda" to false,
            "excludeGuardClauses" to false,
            "excludes" to listOf("**/legacy/**"),
        )

        overrides.forEach { (key, value) ->
            val notification = validate(teamValues() + (key to value)).single()

            assertThat(notification.level).isEqualTo(Notification.Level.Error)
            assertThat(notification.message)
                .startsWith("'style > ReturnCount > $key' is in the wrong place. Why: ")
                .contains("Fix: move the setting to `futured: ReturnCount:`")
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["style: 5", "style:\n  ReturnCount: false"])
    fun `leaves a plain value in place of a section to detekt`(yaml: String) {
        assertThat(validator.validate(YamlConfig.load(yaml.reader()))).isEmpty()
    }

    @Test
    fun `is registered with detekt`() {
        assertThat(ServiceLoader.load(ConfigValidator::class.java)).hasAtLeastOneElementOfType(MovedReturnCountValidator::class.java)
    }

    private fun validate(settings: Map<String, Any>) =
        validator.validate(TestConfig("style" to mapOf("ReturnCount" to settings))).toList()

    /** What detekt gives the validator for a project without an override. */
    private fun teamValues(): Map<String, Any> {
        val defaults = checkNotNull(javaClass.getResourceAsStream("/default-detekt-config.yml")).reader().use(::returnCountValues)
        val team = File(System.getProperty("teamDetektConfig")).reader().use(::returnCountValues)
        assertThat(defaults).isNotEmpty()
        assertThat(team).isNotEmpty()
        return defaults + team
    }

    private fun returnCountValues(yaml: Reader): Map<String, Any> {
        val rule = YamlConfig.load(yaml).subConfig("style").subConfig("ReturnCount")
        return rule.subConfigKeys().associateWith { checkNotNull(rule.valueOrNull<Any>(it)) }
    }

    private companion object {
        val validator = MovedReturnCountValidator()
    }
}
