@file:OptIn(ExperimentalWasmJsInterop::class)

package com.retro99.analytics.implementation

import kotlin.js.ExperimentalWasmJsInterop

/**
 * posthog-kmp's web setup sets no option for what posthog-js would otherwise turn on from the
 * project's remote settings: session replay, surveys, heatmaps, dead clicks, web vitals. Call once before PostHog.setup: posthog-js's
 * init then gets these on top of posthog-kmp's options, so remote settings cannot turn them on.
 * Exception autocapture stays on; posthog-js loads its script from eu-assets.i.posthog.com, which
 * the page policy allows (web/app/src/wasmJsMain/resources/page-policy.js).
 *
 * Also:
 * - no `$pageview`, `$pageleave` or autocapture, whatever posthog-kmp or the project's defaults
 *   say (posthog-kmp maps captureScreenViews to both page options);
 * - the page address, which holds server IDs, book IDs and series names, is cut to its origin
 *   ([postHogSafePageValue]) on every event's properties and on the person's `$set` and
 *   `$set_once`, after posthog-kmp's own before_send;
 * - no flags or remote config request: it would send the first page address as a person
 *   property, and Parrot uses no feature flags.
 *
 * Session replay stays off on the web ([recordsSessions]): posthog-js starts a recording only from the
 * remote config that `advanced_disable_flags` never loads (posthog-js 1.435.8: RemoteConfig.load returns
 * "Remote config is disabled", so `$session_recording_remote_config.enabled` is never set), and the page
 * address the flags request would send is why they stay off. The reader and PDF page keep their
 * `ph-no-capture` class for the day replay is turned on.
 */
internal fun lockDownPostHogJs() = lockDown(postHogJs, ::postHogSafePageValue)

private fun lockDown(postHog: JsAny, safeValue: (String, String) -> String?): Unit = js(
    """{
    if (postHog.__parrotLocked) return;
    const clean = (props) => {
        if (!props || typeof props !== 'object' || Array.isArray(props)) return props;
        const out = {};
        for (const key of Object.keys(props)) {
            const value = props[key];
            if (typeof value !== 'string') {
                out[key] = value;
                continue;
            }
            const safe = safeValue(key, value);
            if (safe != null) out[key] = safe;
        }
        return out;
    };
    // '$' + 'set': a Kotlin raw string reads a dollar before a letter as a template.
    const SET = '$' + 'set';
    const SET_ONCE = SET + '_once';
    const stripPageAddress = (result) => {
        if (!result) return result;
        for (const target of [result, result.properties]) {
            if (!target || typeof target !== 'object') continue;
            if (target[SET]) target[SET] = clean(target[SET]);
            if (target[SET_ONCE]) target[SET_ONCE] = clean(target[SET_ONCE]);
        }
        if (result.properties) result.properties = clean(result.properties);
        return result;
    };
    const init = postHog.init;
    postHog.init = function (token, options, ...rest) {
        const theirs = options ? options.before_send : null;
        return init.call(this, token, Object.assign({}, options, {
            capture_pageview: false,
            capture_pageleave: false,
            autocapture: false,
            advanced_disable_flags: true,
            before_send: (theirs == null ? [] : [].concat(theirs)).concat([stripPageAddress]),
            disable_session_recording: true,
            disable_surveys: true,
            disable_surveys_automatic_display: true,
            disable_conversations: true,
            disable_product_tours: true,
            disable_web_experiments: true,
            capture_heatmaps: false,
            capture_dead_clicks: false,
            capture_performance: false,
            rageclick: false,
        }), ...rest);
    };
    postHog.__parrotLocked = true;
}""",
)
