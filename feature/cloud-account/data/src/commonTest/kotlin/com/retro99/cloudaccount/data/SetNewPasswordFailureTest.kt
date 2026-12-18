package com.retro99.cloudaccount.data

import com.retro99.cloudaccount.domain.CloudAccountException
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNull

class SetNewPasswordFailureTest {
    @Test
    fun `an accepted save is no failure`() {
        assertNull(setNewPasswordFailure(HttpStatusCode.OK, "{}"))
    }

    @Test
    fun `401 and 403 mean the link is expired`() {
        assertIs<CloudAccountException.RecoveryLinkExpired>(setNewPasswordFailure(HttpStatusCode.Unauthorized, "{}"))
        assertIs<CloudAccountException.RecoveryLinkExpired>(setNewPasswordFailure(HttpStatusCode.Forbidden, "{}"))
    }

    @Test
    fun `422 codes are told apart`() {
        assertIs<CloudAccountException.SamePassword>(setNewPasswordFailure(HttpStatusCode.UnprocessableEntity, """{"error_code":"same_password"}"""))
        assertIs<CloudAccountException.WeakPassword>(setNewPasswordFailure(HttpStatusCode.UnprocessableEntity, """{"error_code":"weak_password"}"""))
        assertIs<IllegalStateException>(setNewPasswordFailure(HttpStatusCode.InternalServerError, "oops"))
    }
}
