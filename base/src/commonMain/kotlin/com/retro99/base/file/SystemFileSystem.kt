package com.retro99.base.file

import okio.FileSystem

/** The device's file system: okio's system file system, or the in-memory one in the browser, which has none. */
expect val systemFileSystem: FileSystem
