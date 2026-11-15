package app.farsnap.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthTest {
    @Test
    fun holderOfTokenPassesChallenge() {
        val token = Auth.newToken()
        val nonce = Auth.newNonce()
        assertTrue(Auth.verify(token, nonce, Auth.mac(token, nonce)))
    }

    @Test
    fun wrongTokenFails() {
        val nonce = Auth.newNonce()
        assertFalse(Auth.verify(Auth.newToken(), nonce, Auth.mac(Auth.newToken(), nonce)))
    }

    @Test
    fun answerCannotBeReplayedForNewChallenge() {
        val token = Auth.newToken()
        val old = Auth.mac(token, Auth.newNonce())
        assertFalse(Auth.verify(token, Auth.newNonce(), old))
    }

    @Test
    fun garbageAnswerIsRejectedNotThrown() {
        assertFalse(Auth.verify(Auth.newToken(), Auth.newNonce(), "not base64 !!"))
        assertFalse(Auth.verify("not base64 !!", Auth.newNonce(), "x"))
    }

    @Test
    fun tokensAreRandom() {
        assertNotEquals(Auth.newToken(), Auth.newToken())
    }
}
