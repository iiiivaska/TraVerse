package com.traverse.presentation.core

import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

internal actual fun platformWallClockEpochMs(): Long =
    (NSDate().timeIntervalSince1970 * 1_000.0).toLong()
