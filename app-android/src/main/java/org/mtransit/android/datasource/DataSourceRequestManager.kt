package org.mtransit.android.datasource

import android.content.Context
import androidx.annotation.Discouraged
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.future.future
import kotlinx.coroutines.withContext
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.data.Direction
import org.mtransit.android.commons.data.POIStatus
import org.mtransit.android.commons.data.Route
import org.mtransit.android.commons.data.ServiceUpdates
import org.mtransit.android.commons.data.Trip
import org.mtransit.android.commons.provider.common.ProviderContract.Filter.Companion.toProvidedKeys
import org.mtransit.android.commons.provider.news.NewsProviderContract
import org.mtransit.android.commons.provider.poi.POIProviderContract
import org.mtransit.android.commons.provider.scheduletimestamp.ScheduleTimestampsProviderContract
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateProviderContract
import org.mtransit.android.commons.provider.status.StatusProviderContract
import org.mtransit.android.commons.provider.vehiclelocations.VehicleLocationProviderContract
import org.mtransit.android.commons.provider.vehiclelocations.model.VehicleLocation
import org.mtransit.android.data.AgencyProperties
import org.mtransit.android.data.DataSourceManager
import org.mtransit.android.data.DataSourceType
import org.mtransit.android.data.IAgencyProperties
import org.mtransit.android.data.IPOIProviderProperties
import org.mtransit.android.data.JPaths
import org.mtransit.android.data.NewsProviderProperties
import org.mtransit.android.data.POIManager
import org.mtransit.android.data.ServiceUpdateProviderProperties
import org.mtransit.android.data.StatusProviderProperties
import org.mtransit.android.data.VehicleLocationProviderProperties
import org.mtransit.android.util.KeysManager
import org.mtransit.android.util.UIFeatureFlags
import org.mtransit.commons.FeatureFlags
import java.util.concurrent.ThreadPoolExecutor
import javax.inject.Inject
import javax.inject.Singleton

/**
 * RedundantSuspendModifier: calling [DataSourceManager] on Worker thread with I/O dispatcher
 */
@Suppress("RedundantSuspendModifier")
@Singleton
class DataSourceRequestManager(
    private val appContext: Context,
    private val keysManager: KeysManager,
    private val dataSourcesInMemoryCache: DataSourcesInMemoryCache,
    private val dataSourcesDatabase: DataSourcesDatabase,
    private val ioDispatcher: CoroutineDispatcher,
    private val providerConfigRepository: ProviderConfigRepository,
) : MTLogK.Loggable {

    @Inject
    constructor(
        @ApplicationContext appContext: Context,
        keysManager: KeysManager,
        dataSourcesInMemoryCache: DataSourcesInMemoryCache,
        dataSourcesDatabase: DataSourcesDatabase,
        providerConfigRepository: ProviderConfigRepository,
    ) : this(
        appContext,
        keysManager,
        dataSourcesInMemoryCache,
        dataSourcesDatabase,
        Dispatchers.IO,
        providerConfigRepository,
    )

    companion object {
        private val LOG_TAG: String = DataSourceRequestManager::class.java.simpleName
    }

    override fun getLogTag() = LOG_TAG

    // region agency

    suspend fun ping(agency: IAgencyProperties) = ping(agency.authority)
    suspend fun ping(agencyAuthority: String) = withContext(ioDispatcher) {
        DataSourceManager.ping(appContext, agencyAuthority)
    }

    suspend fun findAgencyAvailableVersionCode(agency: IAgencyProperties, forceAppUpdateRefresh: Boolean = false, inFocus: Boolean = false): Int? =
        withContext(ioDispatcher) {
            DataSourceManager.findAgencyAvailableVersionCode(appContext, agency.authority, forceAppUpdateRefresh, inFocus)
        }

    suspend fun findAgencySetupRequired(agencyProperties: IAgencyProperties): Boolean? = withContext(ioDispatcher) {
        DataSourceManager.findAgencySetupRequired(appContext, agencyProperties.authority)
    }

    suspend fun findAgencyProperties(
        agencyAuthority: String,
        agencyType: DataSourceType,
        isRDS: Boolean,
        logo: JPaths?,
        pkg: String,
        longVersionCode: Long,
        enabled: Boolean,
        trigger: Int
    ): AgencyProperties? = withContext(ioDispatcher) {
        DataSourceManager.findAgencyProperties(appContext, agencyAuthority, agencyType, isRDS, logo, pkg, longVersionCode, enabled, trigger)
    }

    /**
     * ensure agency setup required is false after returning data to avoid useless "Preparing schedule for..." in next Splash screen
     */
    private suspend fun ensureAgencyNotSetupRequired(agencyAuthority: String) = withContext(ioDispatcher) {
        dataSourcesInMemoryCache.getAgency(agencyAuthority)
            ?.takeIf { it.setupRequired }
            ?: return@withContext
        dataSourcesDatabase.agencyPropertiesDao().updateAgencySetupRequired(authority = agencyAuthority, setupRequired = false)
        MTLogK.d(this@DataSourceRequestManager, "Agency '$agencyAuthority' > new setup required: false.")
    }

    // end region

    // region POI

    suspend fun findPOIM(poiProvider: IPOIProviderProperties, poiFilter: POIProviderContract.Filter): POIManager? = withContext(ioDispatcher) {
        findPOIMsInternal(poiProvider, poiFilter).firstOrNull()
            .also { ensureAgencyNotSetupRequired(poiProvider.authority) }
    }

    suspend fun findPOIMs(poiProvider: IPOIProviderProperties, poiFilter: POIProviderContract.Filter): MutableList<POIManager> = withContext(ioDispatcher) {
        findPOIMsInternal(poiProvider, poiFilter)
            .also { ensureAgencyNotSetupRequired(poiProvider.authority) }
    }

    private suspend fun findPOIMsInternal(
        poiProvider: IPOIProviderProperties,
        poiFilter: POIProviderContract.Filter,
    ): MutableList<POIManager> {
        val providedEncryptKeysMap = toProvidedKeys(keysManager.getKeysMap(poiProvider.authority))
        if (UIFeatureFlags.F_IMPORT_PROVIDER_CONFIG) {
            providerConfigRepository.findPOIMs(poiProvider, poiFilter, providedEncryptKeysMap)
                ?.let { return it }
        }
        return DataSourceManager.findPOIMs(
            appContext,
            poiProvider.authority,
            poiFilter.copy(providedEncryptKeysMap = providedEncryptKeysMap),
        )
    }

    // endregion POI

    // region POI - RDS

    suspend fun findAgencyRDSRouteLogo(agencyAuthority: String): JPaths? = withContext(ioDispatcher) {
        DataSourceManager.findAgencyRDSRouteLogo(appContext, agencyAuthority)
    }

    suspend fun findAllRDSAgencyRoutes(agencyAuthority: String): List<Route> = withContext(ioDispatcher) {
        DataSourceManager.findAllRDSAgencyRoutes(appContext, agencyAuthority)
            .also { ensureAgencyNotSetupRequired(agencyAuthority) }
    }

    suspend fun findRDSRoute(agencyAuthority: String, routeId: Long): Route? = withContext(ioDispatcher) {
        DataSourceManager.findRDSRoute(appContext, agencyAuthority, routeId)
            .also { ensureAgencyNotSetupRequired(agencyAuthority) }
    }

    suspend fun findRDSDirection(agencyAuthority: String, directionId: Long): Direction? = withContext(ioDispatcher) {
        DataSourceManager.findRDSDirection(appContext, agencyAuthority, directionId)
            .also { ensureAgencyNotSetupRequired(agencyAuthority) }
    }

    @Suppress("unused")
    @Discouraged(message = "providers read trip IDs directly")
    suspend fun findRDSTrips(agencyAuthority: String, routeId: Long, directionId: Long? = null): List<Trip>? = withContext(ioDispatcher) {
        if (!FeatureFlags.F_EXPORT_TRIP_ID) return@withContext null
        //noinspection DiscouragedApi
        DataSourceManager.findRDSTrips(appContext, agencyAuthority, routeId, directionId)
            .also { ensureAgencyNotSetupRequired(agencyAuthority) }
    }

    suspend fun findRDSRouteDirections(agencyAuthority: String, routeId: Long): List<Direction>? = withContext(ioDispatcher) {
        DataSourceManager.findRDSRouteDirections(appContext, agencyAuthority, routeId)
            .also { ensureAgencyNotSetupRequired(agencyAuthority) }
    }

    // endregion

    // region service update

    @Suppress("unused")
    suspend fun findServiceUpdates(
        serviceUpdateProvider: ServiceUpdateProviderProperties,
        serviceUpdateFilter: ServiceUpdateProviderContract.Filter
    ) = withContext(ioDispatcher) {
        findServiceUpdatesInternal(serviceUpdateProvider, serviceUpdateFilter)
    }

    // Java-friendly bridge
    @JvmOverloads
    fun findServiceUpdatesFuture(
        serviceUpdateProvider: ServiceUpdateProviderProperties,
        serviceUpdateFilter: ServiceUpdateProviderContract.Filter,
        scope: CoroutineScope,
        threadPoolExecutor: ThreadPoolExecutor,
        dispatcher: CoroutineDispatcher = threadPoolExecutor.asCoroutineDispatcher(),
    ) = scope.future(dispatcher) {
        findServiceUpdatesInternal(serviceUpdateProvider, serviceUpdateFilter)
    }

    private suspend fun findServiceUpdatesInternal(
        serviceUpdateProvider: ServiceUpdateProviderProperties,
        serviceUpdateFilter: ServiceUpdateProviderContract.Filter
    ): ServiceUpdates? {
        val providedEncryptKeysMap = toProvidedKeys(keysManager.getKeysMap(serviceUpdateProvider.authority))
        if (UIFeatureFlags.F_IMPORT_PROVIDER_CONFIG) {
            providerConfigRepository.findServiceUpdates(serviceUpdateProvider, serviceUpdateFilter, providedEncryptKeysMap)
                ?.let { return it }
        }
        return DataSourceManager.findServiceUpdates(
            appContext,
            serviceUpdateProvider.authority,
            serviceUpdateFilter.copy(providedEncryptKeysMap = providedEncryptKeysMap),
        )
    }

    // endregion

    // region status

    suspend fun findStatus(statusProvider: StatusProviderProperties, statusFilter: StatusProviderContract.Filter) = withContext(ioDispatcher) {
        findStatusInternal(statusProvider, statusFilter)
    }

    // Java-friendly bridge
    @JvmOverloads
    fun findStatusFuture(
        statusProvider: StatusProviderProperties,
        statusFilter: StatusProviderContract.Filter,
        scope: CoroutineScope,
        threadPoolExecutor: ThreadPoolExecutor,
        dispatcher: CoroutineDispatcher = threadPoolExecutor.asCoroutineDispatcher(),
    ) = scope.future(dispatcher) {
        findStatusInternal(statusProvider, statusFilter)
    }

    private suspend fun findStatusInternal(
        statusProvider: StatusProviderProperties,
        statusFilter: StatusProviderContract.Filter
    ): POIStatus? {
        val providedEncryptKeysMap = toProvidedKeys(keysManager.getKeysMap(statusProvider.authority))
        if (UIFeatureFlags.F_IMPORT_PROVIDER_CONFIG) {
            providerConfigRepository.findStatus(statusProvider, statusFilter, providedEncryptKeysMap)
                ?.let { return it }
        }
        return DataSourceManager.findStatus(
            appContext,
            statusProvider.authority,
            statusFilter.copyWithProvidedEncryptKeysMap(providedEncryptKeysMap),
        )
    }

    // endregion

    // region status - [full] schedule

    suspend fun findScheduleTimestamps(authority: String, scheduleTimestampsFilter: ScheduleTimestampsProviderContract.Filter?) = withContext(ioDispatcher) {
        DataSourceManager.findScheduleTimestamps(appContext, authority, scheduleTimestampsFilter)
    }

    // endregion

    // region vehicle

    suspend fun findRDSVehicleLocations(
        vehicleLocationProviderProperties: VehicleLocationProviderProperties,
        filter: VehicleLocationProviderContract.Filter
    ): List<VehicleLocation>? = withContext(ioDispatcher) {
        if (!UIFeatureFlags.F_CONSUME_VEHICLE_LOCATION) return@withContext null
        val providedEncryptKeysMap = toProvidedKeys(keysManager.getKeysMap(vehicleLocationProviderProperties.authority))
        if (UIFeatureFlags.F_IMPORT_PROVIDER_CONFIG) {
            providerConfigRepository.findVehicleLocations(vehicleLocationProviderProperties, filter, providedEncryptKeysMap)
                ?.let { return@withContext it }
        }
        DataSourceManager.findVehicleLocations(
            appContext,
            vehicleLocationProviderProperties.authority,
            filter.copy(providedEncryptKeysMap = providedEncryptKeysMap),
        )
    }

    // endregion

    // region news

    suspend fun findNews(newsProvider: NewsProviderProperties, newsFilter: NewsProviderContract.Filter) = withContext(ioDispatcher) {
        val providedEncryptKeysMap = toProvidedKeys(keysManager.getKeysMap(newsProvider.authority))
        if (UIFeatureFlags.F_IMPORT_PROVIDER_CONFIG) {
            providerConfigRepository.findNews(newsProvider, newsFilter, providedEncryptKeysMap)
                ?.let { return@withContext it }
        }
        DataSourceManager.findNews(
            appContext,
            newsProvider.authority,
            newsFilter.copy(providedEncryptKeysMap = providedEncryptKeysMap),
        )
    }

    // endregion
}
