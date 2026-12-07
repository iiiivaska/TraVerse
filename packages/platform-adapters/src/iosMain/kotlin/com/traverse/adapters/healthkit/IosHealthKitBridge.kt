package com.traverse.adapters.healthkit

import platform.Foundation.NSError
import platform.HealthKit.HKErrorAuthorizationDenied
import platform.HealthKit.HKErrorAuthorizationNotDetermined
import platform.HealthKit.HKErrorDatabaseInaccessible

object IosHealthKitBridge {
    // INVARIANT: Apple 5.1.3(i) — map NSError strictly by numeric code; never propagate localizedDescription PHI.
    fun mapFetchError(error: NSError): HealthKitFetchResult =
        when (error.code) {
            HKErrorDatabaseInaccessible -> HealthKitFetchResult.DatabaseInaccessible
            HKErrorAuthorizationDenied,
            HKErrorAuthorizationNotDetermined,
            -> HealthKitFetchResult.AuthorizationUnavailable

            else -> HealthKitFetchResult.Failure("HEALTH_OS_ERROR_${error.code}")
        }
}
