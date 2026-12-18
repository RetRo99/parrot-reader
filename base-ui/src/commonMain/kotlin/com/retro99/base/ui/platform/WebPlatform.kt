package com.retro99.base.ui.platform

/** True in the web app, whose device is a browser: texts that say "this phone" have a web wording. */
expect fun isWebPlatform(): Boolean

/**
 * True when the main pointer is a mouse or trackpad (CSS `pointer: fine`): the web then draws
 * scrollbars and denser controls. Touch screens, Android and iPhone keep today's sizes.
 */
expect fun hasFinePointer(): Boolean

expect fun isIosPlatform(): Boolean
