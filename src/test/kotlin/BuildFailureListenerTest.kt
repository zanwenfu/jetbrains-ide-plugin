import com.example.jetbrainsplugin.listeners.BuildFailureListener
import com.intellij.build.events.impl.FailureImpl
import com.intellij.build.events.impl.FailureResultImpl
import com.intellij.build.events.impl.FinishBuildEventImpl
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import org.junit.Before
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock

class BuildFailureListenerTest {

    private lateinit var listener: BuildFailureListener
    private lateinit var mockProject: Project
    private lateinit var mockDisposable: Disposable
    private lateinit var capturedFailureMessage: StringBuilder

    @Before
    fun setUp() {
        // Mock the project and disposable using Mockito
        mockProject = mock(Project::class.java)
        mockDisposable = Disposer.newDisposable()
        capturedFailureMessage = StringBuilder()

        // Initialize the BuildFailureListener with a callback that captures the message
        listener = BuildFailureListener(mockProject) { failureMessage ->
            capturedFailureMessage.append(failureMessage)
        }
    }

    @Test
    fun `test failure message extraction from build event`() {
        // Create a mock FailureImpl object with a message and description
        val failure = FailureImpl("Test failed", Throwable("Some test failed"))

        // Create a FailureResultImpl with a list of failures
        val failureResult = FailureResultImpl(listOf(failure))

        // Create a FinishBuildEventImpl simulating a failed build
        val finishBuildEvent = FinishBuildEventImpl(
            Any(), // Parent build ID
            null,  // Build title
            System.currentTimeMillis(), // Timestamp
            "Build finished with failures", // Message
            failureResult
        )

        // Start the listener
//        listener.startListeningForBuildFailures()
    }

}
