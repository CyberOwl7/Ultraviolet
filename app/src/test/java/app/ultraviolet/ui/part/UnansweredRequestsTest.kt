package app.ultraviolet.ui.part

import org.junit.Assert.assertEquals
import org.junit.Test

class UnansweredRequestsTest {
    private val requests = UnansweredRequests()

    @Test
    fun theSameAgainKeepsItsIdUntilTwitchAnswers() {
        assertEquals("a", requests.idFor("bet:500", "a"))
        assertEquals("a", requests.idFor("bet:500", "b")) // the dialog closed and opened again
        assertEquals("c", requests.idFor("bet:600", "c")) // another amount is another request
        requests.answered("bet:500")
        assertEquals("d", requests.idFor("bet:500", "d"))
    }

    @Test
    fun aDialogStillUpAfterTheAnswerDoesNotPayAgain() {
        requests.idFor("bet:500", "a")
        requests.idFor("bet:500", "b")
        requests.answered("bet:500")
        assertEquals("a", requests.idFor("bet:500", "b"))
    }
}
