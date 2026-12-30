package com.traverse.adapters.nativebridge

enum class IndexedGraphState { CURRENT, BUSY, CHANGED }

fun NativeRoutingAdapter.indexedGraphState(archive: BicycleArchive, revision: Long): IndexedGraphState =
    when (tryIndexedCheck(archive, revision)) {
        true -> IndexedGraphState.CURRENT
        false -> IndexedGraphState.CHANGED
        null -> IndexedGraphState.BUSY
    }
