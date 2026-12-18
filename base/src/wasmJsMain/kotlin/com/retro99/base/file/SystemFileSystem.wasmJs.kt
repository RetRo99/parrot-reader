package com.retro99.base.file

import com.retro99.web.shims.BrowserFileSystem
import okio.FileSystem

actual val systemFileSystem: FileSystem = BrowserFileSystem
