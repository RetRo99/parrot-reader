package com.retro99.base.ui.translate

import com.google.mlkit.common.MlKitException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MlKitFailureTest {
    @Test fun notEnoughSpaceIsNoSpace() {
        assertEquals(TranslationFailure.NoSpace, mlKitFailure(MlKitException("storage", MlKitException.NOT_ENOUGH_SPACE)))
    }

    @Test fun networkIssueIsOffline() {
        assertEquals(TranslationFailure.Offline, mlKitFailure(MlKitException("net", MlKitException.NETWORK_ISSUE)))
    }

    @Test fun ioErrorIsOffline() {
        assertEquals(TranslationFailure.Offline, mlKitFailure(IOException("gone")))
    }

    @Test fun theWordSpaceInAMessageDoesNotMakeItNoSpace() {
        assertEquals(TranslationFailure.Failed, mlKitFailure(MlKitException("no space between tokens", MlKitException.UNKNOWN)))
    }

    @Test fun anythingElseIsFailed() {
        assertEquals(TranslationFailure.Failed, mlKitFailure(IllegalStateException("boom")))
    }
}
