package com.retro99.reader.ui.navigator

/**
 * Utility for detecting taps on sentence elements in the EPUB WebView.
 *
 * This injects JavaScript that:
 * 1. Listens for click events on the document
 * 2. Prefers a generated TTS sentence, then finds the closest element with an ID
 * 3. Calls a native callback with the fragment ID
 *
 * Double-tap recognition is handled by [SentenceDoubleTapRecognizer] in common Kotlin code.
 * This script only reports each tap with the element ID.
 *
 * The callback is registered via a JavaScript interface on Android or message handler on iOS.
 */
object DoubleTapDetector {

    /**
     * JavaScript code to inject for tap detection on sentence elements.
     *
     * This script:
     * - Listens for 'click' events (single taps)
     * - Prefers the generated TTS sentence ancestor over nested IDs
     * - Falls back to the nearest element with an ID for media-overlay sentences
     * - Calls a native callback with the fragment ID
     *
     * Native code is responsible for double-tap detection timing.
     *
     * The callback name is configurable to support different platforms:
     * - Android: Uses JavaScriptInterface with a specific method name
     * - iOS: Uses WKScriptMessageHandler
     *
     * @param callbackName The name of the native callback function to invoke
     */
    fun getTapDetectionScript(callbackName: String = "SentenceTap"): String {
        return """
            (function() {
                // Prevent multiple injections
                if (window.__tapDetectorInstalled) return;
                window.__tapDetectorInstalled = true;

                function reportTap(fragmentId) {
                    try {
                        if (typeof $callbackName !== 'undefined' && $callbackName.onTap) {
                            $callbackName.onTap(fragmentId);
                        } else if (
                            window.webkit &&
                            window.webkit.messageHandlers &&
                            window.webkit.messageHandlers.$callbackName
                        ) {
                            window.webkit.messageHandlers.$callbackName.postMessage(fragmentId);
                        }
                    } catch (e) {
                        console.error('Tap callback error:', e);
                    }
                }

                // A tap in the gap between two lines lands on the paragraph, not on a sentence
                // (QA-BUG-0690). The rule takes numbers and flags only: it is run in node by
                // GapTapRuleTest. The owner is the sentence whose line is nearest the point, when the point is inside a
                // text block (not its margin), not on an image or a link, and near a line; a tap that lands within
                // `tolerance` of the sentence the tap before it chose, a moment ago, keeps that sentence, so two taps
                // that straddle a sentence boundary are one gesture.
                function rectDistance(x, y, r) {
                    var dx = Math.max(r.left - x, 0, x - r.right);
                    var dy = Math.max(r.top - y, 0, y - r.bottom);
                    return Math.sqrt(dx * dx + dy * dy);
                }
                window.__parrotGapTap = function(input) {
                    var b = input.block;
                    if (input.blocked || input.container) return '';
                    if (input.x < b.left || input.x > b.right || input.y < b.top || input.y > b.bottom) return '';
                    var best = null, bestDistance = Infinity, previousDistance = Infinity;
                    input.candidates.forEach(function(candidate) {
                        var distance = Infinity;
                        candidate.rects.forEach(function(r) { distance = Math.min(distance, rectDistance(input.x, input.y, r)); });
                        if (distance < bestDistance) { best = candidate.id; bestDistance = distance; }
                        if (input.previous && candidate.id === input.previous.id) previousDistance = distance;
                    });
                    if (best === null || bestDistance > input.maxGap) return '';
                    if (input.previous && input.now - input.previous.at < 1000 && previousDistance <= bestDistance + input.tolerance) {
                        return input.previous.id;
                    }
                    return best;
                };
                var TEXT_BLOCKS = 'p, li, h1, h2, h3, h4, h5, h6, blockquote, dd, dt, td, th, figcaption, div';
                var BLOCKS_INSIDE = 'p, li, h1, h2, h3, h4, h5, h6, blockquote, dd, dt, table, ul, ol, div, figure';
                var lastGapTap = null;
                function gapSentence(event, rememberGap) {
                    var target = event.target;
                    var block = target && target.closest ? target.closest(TEXT_BLOCKS) : null;
                    if (!block || !(block.textContent || '').trim()) return null;
                    var candidates = [];
                    function addCandidates(elements) {
                        Array.prototype.forEach.call(elements, function(el) {
                            if (!el.id) return;
                            var rects = [];
                            for (var i = 0; i < el.getClientRects().length; i++) rects.push(el.getClientRects()[i]);
                            if (rects.length) candidates.push({ id: el.id, rects: rects });
                        });
                    }
                    // Parrot's spans, or a media overlay book's own sentence elements (SentenceMarkProbe's selector).
                    addCandidates(block.querySelectorAll('.parrot-sentence, [id*=".xhtml-sentence"]'));
                    // A media overlay book can name its sentences anything (mo-6-216-3): its id'd leaves are the sentences.
                    if (!candidates.length) {
                        addCandidates(Array.prototype.filter.call(block.querySelectorAll('[id]'), function(el) {
                            return !(el.querySelector && el.querySelector('[id]'));
                        }));
                    }
                    if (!candidates.length) return null;
                    var box = block.getBoundingClientRect();
                    var lineHeight = parseFloat(getComputedStyle(block).lineHeight) || (candidates[0].rects[0].height || 20);
                    var now = Date.now();
                    var id = window.__parrotGapTap({
                        x: event.clientX, y: event.clientY,
                        block: { left: box.left, top: box.top, right: box.right, bottom: box.bottom },
                        blocked: !!target.closest('a, img, svg, picture, video, audio, canvas, button, input, select, textarea'),
                        container: !!block.querySelector(BLOCKS_INSIDE),
                        candidates: candidates,
                        maxGap: lineHeight,
                        tolerance: Math.max(2, lineHeight / 8),
                        previous: lastGapTap, now: now
                    });
                    if (id && rememberGap) lastGapTap = { id: id, at: now };
                    return id ? document.getElementById(id) : null;
                }

                function tappedFragment(event, rememberGap) {
                    var element = event.target;
                    var ttsSentence = element && element.closest
                        ? element.closest('.parrot-sentence')
                        : null;
                    if (!ttsSentence) ttsSentence = gapSentence(event, rememberGap);
                    if (ttsSentence && ttsSentence.id) return ttsSentence.id;
                    // A page with Parrot's sentence marks has no other sentences: the id walk below is for media
                    // overlay books, and here it would name a section (QA-BUG-0692).
                    if (document.querySelector('.parrot-sentence')) return '';

                    while (element && element !== document.body) {
                        // A box that holds paragraphs (a chapter's <section>) is no sentence: a tap on its blank space names
                        // nothing; naming it started narration at the chapter's first sentence (2026-12-10 user report).
                        if (element.querySelector && element.querySelector(BLOCKS_INSIDE)) return '';
                        if (element.id) return element.id;
                        element = element.parentElement;
                    }
                    return '';
                }

                // Web input routing needs the same hit answer before forwarding a pointer to Compose.
                window.__parrotTapFragmentAt = function(event) { return tappedFragment(event, false); };
                document.addEventListener('click', function(event) {
                    reportTap(tappedFragment(event, true));
                }, { passive: true });
            })();
        """.trimIndent()
    }

    /**
     * JavaScript code to remove the tap detector.
     * Call this when cleaning up the WebView.
     */
    fun getRemoveTapDetectorScript(): String {
        return """
            (function() {
                window.__tapDetectorInstalled = false;
            })();
        """.trimIndent()
    }
}
