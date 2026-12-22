package legacy

import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.engine.support.descriptor.MethodSource
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier
import org.junit.platform.launcher.TestPlan
import java.io.File
import java.net.URLDecoder
import java.util.concurrent.ConcurrentLinkedQueue

/** Writes one line per finished or skipped test, because a JUnit XML name does not tell the method of a parameterized run. */
class Methods : TestExecutionListener {
    private val lines = ConcurrentLinkedQueue<String>()

    override fun executionFinished(
        test: TestIdentifier,
        result: TestExecutionResult,
    ) {
        if (test.isTest || result.status == TestExecutionResult.Status.FAILED) record(test, result.status.name, result.throwable.map { it.toString() }.orElse(""))
    }

    override fun executionSkipped(
        test: TestIdentifier,
        reason: String,
    ) = record(test, "SKIPPED", reason)

    override fun testPlanExecutionFinished(plan: TestPlan) {
        if (lines.isNotEmpty()) File(System.getProperty("legacy.methods")).appendText(lines.joinToString("\n", postfix = "\n"))
        lines.clear()
    }

    private fun record(
        test: TestIdentifier,
        status: String,
        detail: String,
    ) {
        val name = (test.source.orElse(null) as? MethodSource)?.let { "${it.className}#${it.methodName}" } ?: spec(test.uniqueId)
        lines += listOf(status, name, detail.lineSequence().first().take(300)).joinToString("\t")
    }

    private fun spec(id: String): String =
        KOTEST.find(id)?.destructured?.let { (spec, name) -> "$spec#${URLDecoder.decode(name.replace("+", "%2B"), Charsets.UTF_8)}" } ?: id

    private companion object {
        val KOTEST = Regex("\\[spec:([^]]+)]/\\[test:(.+)]")
    }
}
