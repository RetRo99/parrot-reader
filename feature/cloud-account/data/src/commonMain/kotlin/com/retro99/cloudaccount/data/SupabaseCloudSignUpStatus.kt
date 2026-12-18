package com.retro99.cloudaccount.data

import com.retro99.cloud.implementation.PUBLIC_REQUEST_HEADER
import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.cloudaccount.domain.CloudSignUpStatus
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Duration.Companion.seconds

@Single(binds = [CloudSignUpStatus::class])
internal class SupabaseCloudSignUpStatus(
    @Provided private val clientProvider: SupabaseClientProvider,
) : CloudSignUpStatus {
    // A plain public call: nobody is signed in while signing up, and PostgREST answers true or false.
    // Five seconds at most: a slow answer is no answer, and the ordinary error shows.
    override suspend fun isClosed(): Boolean {
        if (!clientProvider.isConfigured) return false
        val client = clientProvider.client
        return askSignUpClosed(ASK_TIMEOUT) {
            val response = client.httpClient.request("${client.supabaseHttpUrl}/rest/v1/rpc/get_cloud_signup_open") {
                method = HttpMethod.Post
                header(PUBLIC_REQUEST_HEADER, "1")
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
            if (response.status.isSuccess()) response.bodyAsText().trim().toBooleanStrictOrNull() else null
        }
    }

    private companion object {
        val ASK_TIMEOUT = 5.seconds
    }
}
