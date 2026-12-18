package com.retro99.saved.data.readwise

/** Whether this platform's secret store seals the Readwise token ("wc1:" on the web); Android and iPhone keep their own encrypted preferences and store it plain there. */
internal expect val readwiseTokenIsSealed: Boolean
