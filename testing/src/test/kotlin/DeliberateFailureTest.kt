import org.junit.Assert.fail
import org.junit.Test

class DeliberateFailureTest {
    @Test
    fun failsOnPurposeToShowCiReportsIt() = fail("Deliberate failure, reverted in the next commit")
}
