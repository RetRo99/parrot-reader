package com.retro99.reader.ui.navigator

/**
 * Whether [hrefIsFacing] (the href is one of the facing resources on screen; false on a reflowable book) counts as a
 * visible fixed resource: only when more than one resource is in view. A single fixed page is not a spread (QA-BUG-1839
 * round 1 broke Play from here on single-page fixed books by treating it as one).
 */
internal fun isFixedSpreadResource(resourcesInView: Int, hrefIsFacing: Boolean?): Boolean = resourcesInView > 1 && hrefIsFacing == true
