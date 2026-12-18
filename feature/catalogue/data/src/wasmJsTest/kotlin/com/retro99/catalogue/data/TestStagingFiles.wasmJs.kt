package com.retro99.catalogue.data

// Staging on web lives in the browser's book store, which a bare test page does not have: the disk-style
// CatalogueStagingFilesTest is an Android and iPhone test (skipped on web in web/test-config karma config).
internal actual fun newTestStagingFiles(): Pair<CatalogueStagingFiles, () -> Unit> = WebCatalogueStagingFiles() to {}
