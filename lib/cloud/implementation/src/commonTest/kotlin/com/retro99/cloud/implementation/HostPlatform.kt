package com.retro99.cloud.implementation

/**
 * Gives the Supabase SDK what a real app gives it at startup. On Android its default PKCE
 * code verifier cache needs the application Context that androidx.startup stores; a host JVM
 * has none.
 */
expect fun prepareSupabaseHostPlatform()
