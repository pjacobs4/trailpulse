package dev.trailpulse.core

/** Exact vendor UUIDs documented by markdotai/emtb; generic battery/CSC UUIDs
 * cannot identify Shimano. An advertisement identifies a candidate, not decoder
 * compatibility: the telemetry service/characteristic must also be discovered.
 */
object ShimanoDiscovery {
    const val ADVERTISING_SERVICE="000018ff-5348-494d-414e-4f5f424c4500"
    val serviceUuids=setOf(ADVERTISING_SERVICE,ShimanoDecoder.SERVICE)

    fun matches(services: Iterable<String>) = services.any { candidate ->
        serviceUuids.any { it.equals(candidate,ignoreCase=true) }
    }

    fun hasTelemetry(services: Map<String,List<String>>) = services.any { (service,characteristics) ->
        service.equals(ShimanoDecoder.SERVICE,ignoreCase=true) &&
            characteristics.any { it.equals(ShimanoDecoder.TELEMETRY,ignoreCase=true) }
    }
}
