package legacy

import org.junit.jupiter.api.extension.ConditionEvaluationResult
import org.junit.jupiter.api.extension.ExecutionCondition
import org.junit.jupiter.api.extension.ExtensionContext

/** Skips the removed and internal methods of tests.txt and reports the reason written there. */
class Excluded : ExecutionCondition {
    override fun evaluateExecutionCondition(context: ExtensionContext): ConditionEvaluationResult =
        context.testMethod
            .map { method -> context.requiredTestClass.name.let { reasons["$it#${method.name}"] ?: reasons["$it#*"] } }
            .map { ConditionEvaluationResult.disabled(it) }
            .orElse(ConditionEvaluationResult.enabled(""))

    private companion object {
        val reasons =
            Excluded::class.java
                .getResource("/tests.txt")!!
                .readText()
                .lines()
                .map { line -> line.split("|").map { it.trim() } }
                .filter { it.size == 3 && "#" in it[0] && it[1] in setOf("removed", "internal", "absent") }
                .associate { (name, category, reason) -> name to "$category: $reason" }
    }
}
