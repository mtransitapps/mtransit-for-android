@file:Suppress("unused")

package org.mtransit.android.commons.data

import org.mtransit.android.data.IAgencyProperties

fun mkDefaultPOI(
    agency: IAgencyProperties? = null,
    authority: String = agency?.authority ?: "authority",
    id: Int = 1,
    @DataSourceTypeId.DataSourceType dataSourceTypeId: Int = agency?.type?.id ?: DataSourceTypeId.INVALID,
    @POI.ItemViewType type: Int = POI.ITEM_VIEW_TYPE_BASIC_POI,
    @POI.ItemStatusType statusType: Int = POI.ITEM_STATUS_TYPE_NONE,
    @POI.ItemActionType actionsType: Int = POI.ITEM_ACTION_TYPE_NONE,
    lat: Double = 1.0,
    lng: Double = 2.0,
    name: String = "name #$id",
) = makeDefaultPOI(
    authority = authority,
    id = id,
    dataSourceTypeId = dataSourceTypeId,
    type = type,
    statusType = statusType,
    actionsType = actionsType,
    lat = lat,
    lng = lng,
    name = name,
)

fun mkBikeStation(
    agency: IAgencyProperties? = null,
    authority: String = agency?.authority ?: "authority",
    dataSourceTypeId: Int = agency?.type?.id ?: DataSourceTypeId.BIKE,
    id: Int = 1,
    name: String = "name #$id",
    lat: Double = 1.0,
    lng: Double = 2.0,
) = makeBikeStation(
    authority = authority,
    id = id,
    dataSourceTypeId = dataSourceTypeId,
    name = name,
    lat = lat,
    lng = lng,
)

fun makeRDS(
    agency: IAgencyProperties? = null,
    authority: String = agency?.authority ?: "authority",
    routeId: Long = 1L,
    routeOriginalIdHash: Int? = routeId.toString().hashCode(),
    @DataSourceTypeId.DataSourceType dataSourceTypeId: Int = agency?.type?.id ?: DataSourceTypeId.INVALID,
    routeType: Int? = null, // custom route type != agency type
    route: Route = mkRoute(
        authority = authority,
        id = routeId,
        originalIdHash = routeOriginalIdHash,
        type = routeType,
    ),
    originalDirectionId: Int? = 1,
    directionId: Long = originalDirectionId?.let { routeId * 100L + it } ?: (routeId * 100L + 9L),
    direction: Direction = mkDirection(
        authority = authority,
        originalId = originalDirectionId,
        id = directionId,
        routeId = routeId,
    ),
    stopId: Int = 1,
    stopOriginalIdHash: Int? = stopId.toString().hashCode(), // stopId, // "$stopId".hashCode()
    stopName: String = "Stop #$stopId",
    stopLat: Double = 1.0,
    stopLng: Double = 2.0,
    stopTimeZoneId: String? = "UTC",
    stop: Stop = mkStop(
        stopId = stopId,
        stopName = stopName,
        stopLat = stopLat,
        stopLng = stopLng,
        stopOriginalIdHash = stopOriginalIdHash,
        stopTimeZoneId = stopTimeZoneId,
    ),
    isNoPickup: Boolean = false,
    alwaysLastTripStop: Boolean = false,
) = makeRouteDirectionStop(
    dataSourceTypeId = dataSourceTypeId,
    route = route,
    direction = direction,
    stop = stop,
    noPickup = isNoPickup,
    alwaysLastTripStop = alwaysLastTripStop,
)

fun mkRoute(
    authority: String = "authority",
    id: Long = 1L,
    shortName: String = "#$id",
    longName: String = "route $id",
    color: String = "color",
    originalIdHash: Int? = id.toString().hashCode(),
    type: Int? = null, // custom route type != agency type
) = makeRoute(
    authority = authority,
    id = id,
    shortName = shortName,
    longName = longName,
    color = color,
    originalIdHash = originalIdHash,
    type = type,
)

fun mkDirection(
    authority: String = "authority",
    routeId: Long = 1L,
    originalId: Int? = 1,
    id: Long = originalId?.let { routeId * 100L + it } ?: (routeId * 100L + 9L),
    headsign: String = "Head-Sign $originalId",
    headsignType: Int = Direction.HEADSIGN_TYPE_STRING,
) = makeDirection(
    authority = authority,
    id = id,
    headsignType = headsignType,
    headsignValue = headsign,
    routeId = routeId,
)

fun mkStop(
    stopId: Int = 1,
    stopCode: String = "#$stopId",
    stopName: String = "Stop #$stopId",
    stopLat: Double = 1.0,
    stopLng: Double = 2.0,
    stopAccessibility: Int = Accessibility.DEFAULT,
    stopOriginalIdHash: Int? = stopId.toString().hashCode(), // stopId, // "$stopId".hashCode()
    stopTimeZoneId: String? = "UTC",
) = makeStop(
    stopId = stopId,
    stopCode = stopCode,
    stopName = stopName,
    stopLat = stopLat,
    stopLng = stopLng,
    stopAccessibility = stopAccessibility,
    stopOriginalIdHash = stopOriginalIdHash,
    stopTimeZoneId = stopTimeZoneId,
)
