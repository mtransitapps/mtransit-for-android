package org.mtransit.android.datasource

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.annotation.VisibleForTesting
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.decodeFromJsonElement
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.UriUtils
import org.mtransit.android.commons.data.News
import org.mtransit.android.commons.data.POIStatus
import org.mtransit.android.commons.data.ServiceUpdate
import org.mtransit.android.commons.data.ServiceUpdates
import org.mtransit.android.commons.getAppLongVersionCode
import org.mtransit.android.commons.getInstalledProviderWithMetaData
import org.mtransit.android.commons.isAppEnabled
import org.mtransit.android.commons.provider.CleverDevicesProvider
import org.mtransit.android.commons.provider.GBFSProvider
import org.mtransit.android.commons.provider.GTFSRealTimeProvider
import org.mtransit.android.commons.provider.InstagramNewsProvider
import org.mtransit.android.commons.provider.NextBusProvider
import org.mtransit.android.commons.provider.OneBusAwayProvider
import org.mtransit.android.commons.provider.RSSNewsProvider
import org.mtransit.android.commons.provider.RTCQuebecProvider
import org.mtransit.android.commons.provider.ReginaTransitProvider
import org.mtransit.android.commons.provider.StmInfoApiProvider
import org.mtransit.android.commons.provider.TwitterNewsProvider
import org.mtransit.android.commons.provider.WinnipegTransitProvider
import org.mtransit.android.commons.provider.YouTubeNewsProvider
import org.mtransit.android.commons.provider.bike.BikeStationConfig
import org.mtransit.android.commons.provider.ca.info.stm.StmInfoApiConfig
import org.mtransit.android.commons.provider.cleverdevices.CleverDevicesConfig
import org.mtransit.android.commons.provider.common.ConfigurableProvider
import org.mtransit.android.commons.provider.common.MTContentProvider
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.ProviderConfig.Companion.ProviderCapability
import org.mtransit.android.commons.provider.common.ProviderConfig.Companion.toConfig
import org.mtransit.android.commons.provider.common.ProviderConfigContract
import org.mtransit.android.commons.provider.common.sharedJson
import org.mtransit.android.commons.provider.gtfs.GtfsRealTimeConfig
import org.mtransit.android.commons.provider.news.NewsProviderContract
import org.mtransit.android.commons.provider.news.instagram.InstagramNewsConfig
import org.mtransit.android.commons.provider.news.rss.RssNewsConfig
import org.mtransit.android.commons.provider.news.twitter.TwitterNewsConfig
import org.mtransit.android.commons.provider.news.youtube.YouTubeNewsConfig
import org.mtransit.android.commons.provider.nextbus.NextBusConfig
import org.mtransit.android.commons.provider.onebusaway.OneBusAwayConfig
import org.mtransit.android.commons.provider.poi.POIProviderContract
import org.mtransit.android.commons.provider.regina.ReginaTransitConfig
import org.mtransit.android.commons.provider.rtcquebec.RtcQuebecConfig
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateProviderContract
import org.mtransit.android.commons.provider.status.StatusProviderContract
import org.mtransit.android.commons.provider.vehiclelocations.VehicleLocationProviderContract
import org.mtransit.android.commons.provider.vehiclelocations.model.VehicleLocation
import org.mtransit.android.commons.provider.winnipegtransit.WinnipegTransitConfig
import org.mtransit.android.data.DataSourceManager
import org.mtransit.android.data.IPOIProviderProperties
import org.mtransit.android.data.IProviderProperties
import org.mtransit.android.data.ITargetedProviderProperties
import org.mtransit.android.data.NewsProviderProperties
import org.mtransit.android.data.POIManager
import org.mtransit.android.data.ProviderConfigEntity
import org.mtransit.android.data.ServiceUpdateProviderProperties
import org.mtransit.android.data.StatusProviderProperties
import org.mtransit.android.data.VehicleLocationProviderProperties
import org.mtransit.android.data.toShortAuthority
import org.mtransit.commons.model.Secret
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProviderConfigRepository @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val pm: PackageManager,
    dataSourcesDatabase: DataSourcesDatabase,
) : MTLogK.Loggable {

    private class LocalQueryRoute(
        val capability: @ProviderCapability String,
        val path: String,
        val providerTypes: Map<String, String>,
    )

    companion object {
        private val LOG_TAG: String = ProviderConfigRepository::class.java.simpleName

        private val poiRoute = LocalQueryRoute(
            ProviderConfig.CAPABILITY_POI,
            POIProviderContract.POI_PATH,
            mapOf(
                GBFSProvider::class.java.name to ProviderConfig.TYPE_GBFS,
            ),
        )
        private val statusRoute = LocalQueryRoute(
            ProviderConfig.CAPABILITY_STATUS,
            StatusProviderContract.STATUS_PATH,
            mapOf(
                GTFSRealTimeProvider::class.java.name to ProviderConfig.TYPE_GTFS_REAL_TIME,
                CleverDevicesProvider::class.java.name to ProviderConfig.TYPE_CLEVER_DEVICES,
                GBFSProvider::class.java.name to ProviderConfig.TYPE_GBFS,
                NextBusProvider::class.java.name to ProviderConfig.TYPE_NEXT_BUS,
                OneBusAwayProvider::class.java.name to ProviderConfig.TYPE_ONE_BUS_AWAY,
                ReginaTransitProvider::class.java.name to ProviderConfig.TYPE_REGINA_TRANSIT,
                RTCQuebecProvider::class.java.name to ProviderConfig.TYPE_RTC_QUEBEC,
                StmInfoApiProvider::class.java.name to ProviderConfig.TYPE_STM_INFO_API,
                WinnipegTransitProvider::class.java.name to ProviderConfig.TYPE_WINNIPEG_TRANSIT,
            ),
        )
        private val serviceUpdateRoute = LocalQueryRoute(
            ProviderConfig.CAPABILITY_SERVICE_UPDATE,
            ServiceUpdateProviderContract.SERVICE_UPDATE_PATH,
            mapOf(
                GTFSRealTimeProvider::class.java.name to ProviderConfig.TYPE_GTFS_REAL_TIME, // service updates only (status still from module)
                NextBusProvider::class.java.name to ProviderConfig.TYPE_NEXT_BUS, // status still from module
                RTCQuebecProvider::class.java.name to ProviderConfig.TYPE_RTC_QUEBEC,
                StmInfoApiProvider::class.java.name to ProviderConfig.TYPE_STM_INFO_API, // status still from module
            ),
        )
        private val vehicleLocationRoute = LocalQueryRoute(
            ProviderConfig.CAPABILITY_VEHICLE_LOCATION,
            VehicleLocationProviderContract.VEHICLE_LOCATION_PATH,
            mapOf(
                GTFSRealTimeProvider::class.java.name to ProviderConfig.TYPE_GTFS_REAL_TIME,
                NextBusProvider::class.java.name to ProviderConfig.TYPE_NEXT_BUS, // status still from module
            ),
        )
        private val newsRoute = LocalQueryRoute(
            ProviderConfig.CAPABILITY_NEWS,
            NewsProviderContract.NEWS_PATH,
            mapOf(
                InstagramNewsProvider::class.java.name to ProviderConfig.TYPE_INSTAGRAM,
                RSSNewsProvider::class.java.name to ProviderConfig.TYPE_RSS,
                TwitterNewsProvider::class.java.name to ProviderConfig.TYPE_TWITTER,
                YouTubeNewsProvider::class.java.name to ProviderConfig.TYPE_YOUTUBE,
                WinnipegTransitProvider::class.java.name to ProviderConfig.TYPE_WINNIPEG_TRANSIT, // news only (status still from module)
            ),
        )
        private val providerTypes =
            poiRoute.providerTypes +
                serviceUpdateRoute.providerTypes +
                vehicleLocationRoute.providerTypes +
                statusRoute.providerTypes +
                newsRoute.providerTypes
    }

    override fun getLogTag() = LOG_TAG

    private val dao = dataSourcesDatabase.providerConfigDao()
    private val mutex = Mutex()
    private val entries = ConcurrentHashMap<String, CachedConfig>()

    @VisibleForTesting
    internal var providerFactory: (String) -> MTContentProvider = { type ->
        when (type) {
            ProviderConfig.TYPE_GTFS_REAL_TIME -> GTFSRealTimeProvider()
            ProviderConfig.TYPE_GBFS -> GBFSProvider()
            ProviderConfig.TYPE_NEXT_BUS -> NextBusProvider()
            ProviderConfig.TYPE_ONE_BUS_AWAY -> OneBusAwayProvider()
            ProviderConfig.TYPE_CLEVER_DEVICES -> CleverDevicesProvider()
            ProviderConfig.TYPE_INSTAGRAM -> InstagramNewsProvider()
            ProviderConfig.TYPE_RSS -> RSSNewsProvider()
            ProviderConfig.TYPE_TWITTER -> TwitterNewsProvider()
            ProviderConfig.TYPE_YOUTUBE -> YouTubeNewsProvider()
            ProviderConfig.TYPE_REGINA_TRANSIT -> ReginaTransitProvider()
            ProviderConfig.TYPE_RTC_QUEBEC -> RTCQuebecProvider()
            ProviderConfig.TYPE_STM_INFO_API -> StmInfoApiProvider()
            ProviderConfig.TYPE_WINNIPEG_TRANSIT -> WinnipegTransitProvider()
            else -> throw IllegalArgumentException("Unsupported local provider type")
        }
    }

    private class CachedConfig(val pkg: String, val versionCode: Long, val config: ProviderConfig) {
        var runtime: MTContentProvider? = null
        var closed = false

        fun close() = synchronized(this) {
            closed = true
            (runtime as? ConfigurableProvider)?.closeConfiguredRuntime()
            runtime = null
        }
    }

    /**
     * @param providers all known providers (POI, news, vehicle locations, service updates...) supporting imported config
     */
    suspend fun refreshConfigs(providers: List<IProviderProperties>) = mutex.withLock {
        val providersByAuthority = providers.groupBy { it.authority }
        val authorities = providersByAuthority.keys.toList()
        dao.deleteExcept(authorities)
        (entries.keys - providersByAuthority.keys).forEach(::evict)
        providersByAuthority.forEach { (authority, authorityProviders) ->
            yield()
            refresh(authority, authorityProviders)
        }
    }

    private fun evict(authority: String) {
        entries.remove(authority)?.close()
    }

    @VisibleForTesting
    internal var makeUri: (providerAuthority: String, path: String) -> Uri = { providerAuthority, path ->
        UriUtils.newContentUri(providerAuthority).buildUpon()
            .appendPath(path)
            .build()
    }

    @Suppress("RedundantSuspendModifier")
    suspend fun findPOIMs(
        provider: IPOIProviderProperties,
        filter: POIProviderContract.Filter,
        mainAppEncodedKeys: Secret<Map<String, String>>?,
    ): MutableList<POIManager>? = queryLocal(
        provider = provider,
        route = poiRoute,
        mainAppEncodedKeys = mainAppEncodedKeys,
        makeSelection = { keys -> filter.copy(providedEncryptKeysMap = keys).toJsonString() },
    ) { cursor ->
        DataSourceManager.getPOIMs(cursor, provider.authority)
    }

    @Suppress("RedundantSuspendModifier")
    suspend fun findStatus(
        provider: StatusProviderProperties,
        filter: StatusProviderContract.Filter,
        mainAppEncodedKeys: Secret<Map<String, String>>?,
    ): POIStatus? = queryLocal(
        provider = provider,
        route = statusRoute,
        mainAppEncodedKeys = mainAppEncodedKeys,
        makeSelection = { keys ->
            requireNotNull(filter.copyWithProvidedEncryptKeysMap(keys).toJsonString()) { "Cannot serialize status filter" }
        },
    ) { cursor ->
        DataSourceManager.getPOIStatus(cursor)
    }

    suspend fun findServiceUpdates(
        provider: ServiceUpdateProviderProperties,
        filter: ServiceUpdateProviderContract.Filter,
        mainAppEncodedKeys: Secret<Map<String, String>>?,
    ): ServiceUpdates? = queryLocal(
        provider = provider,
        route = serviceUpdateRoute,
        mainAppEncodedKeys = mainAppEncodedKeys,
        makeSelection = { keys -> filter.copy(providedEncryptKeysMap = keys).toJsonString() },
    ) { cursor ->
        cursor.toServiceUpdates()
    }

    private fun Cursor.toServiceUpdates() = ServiceUpdates().apply {
        if (moveToFirst()) {
            do {
                add(ServiceUpdate.fromCursor(this@toServiceUpdates))
            } while (moveToNext())
        }
    }

    suspend fun findVehicleLocations(
        provider: VehicleLocationProviderProperties,
        filter: VehicleLocationProviderContract.Filter,
        mainAppEncodedKeys: Secret<Map<String, String>>?,
    ): List<VehicleLocation>? = queryLocal(
        provider = provider,
        route = vehicleLocationRoute,
        mainAppEncodedKeys = mainAppEncodedKeys,
        makeSelection = { keys -> filter.copy(providedEncryptKeysMap = keys).toJsonString() },
    ) { cursor ->
        cursor.toVehicleLocations(provider.authority)
    }

    private fun Cursor.toVehicleLocations(authority: String) = ArrayList<VehicleLocation>(count).apply {
        if (moveToFirst()) {
            do {
                add(VehicleLocation.fromCursor(this@toVehicleLocations, authority))
            } while (moveToNext())
        }
    }

    suspend fun findNews(
        provider: NewsProviderProperties,
        filter: NewsProviderContract.Filter,
        mainAppEncodedKeys: Secret<Map<String, String>>?,
    ): ArrayList<News>? = queryLocal(
        provider = provider,
        route = newsRoute,
        mainAppEncodedKeys = mainAppEncodedKeys,
        makeSelection = { keys -> filter.copy(providedEncryptKeysMap = keys).toJsonString() },
    ) { cursor ->
        cursor.toNews(provider.authority)
    }

    private fun Cursor.toNews(authority: String) = ArrayList<News>(count).apply {
        if (moveToFirst()) {
            do {
                add(News.fromCursorStatic(this@toNews, authority))
            } while (moveToNext())
        }
    }

    /**
     * @return NULL if local runtime is unavailable (use ContentProvider)
     */
    private suspend fun <T> queryLocal(
        provider: IProviderProperties,
        route: LocalQueryRoute,
        mainAppEncodedKeys: Secret<Map<String, String>>?,
        makeSelection: (providedEncryptKeysMap: Secret<Map<String, String>>) -> String,
        parseCursor: (Cursor) -> T,
    ): T? {
        val cachedConfig = getConfigForQuery(provider, route) ?: return null
        val providerConfig = cachedConfig.config
        val keys = buildMap {
            putAll(providerConfig.encSecrets)
            putAll(mainAppEncodedKeys?.data.orEmpty())
        }
        val uri = makeUri(provider.authority, route.path)
        return try {
            val selection = makeSelection(Secret(keys))
            synchronized(cachedConfig) {
                if (cachedConfig.closed) {
                    MTLogK.d(this, "Local provider runtime replaced for '${provider.authority}'; use ContentProvider.")
                    return@synchronized null
                }
                val runtime = cachedConfig.runtime ?: createRuntime(providerConfig).also { cachedConfig.runtime = it }
                runtime.queryMT(uri, null, selection, null, null)?.use(parseCursor)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SQLiteException) {
            MTLogK.w(this, "Local provider cache unavailable for '${provider.authority}'; use ContentProvider.")
            null
        } catch (_: SecurityException) {
            MTLogK.w(this, "Local provider permission denied for '${provider.authority}'; use ContentProvider.")
            null
        } catch (_: IllegalArgumentException) {
            // Provider/config exceptions can contain request keys.
            MTLogK.w(this, "Invalid local provider request or config for '${provider.authority}'; use ContentProvider.")
            null
        } catch (_: IllegalStateException) {
            MTLogK.w(this, "Local provider runtime unavailable for '${provider.authority}'; use ContentProvider.")
            null
        }
    }

    private suspend fun getConfigForQuery(provider: IProviderProperties, route: LocalQueryRoute): CachedConfig? {
        if (provider.pkg == appContext.packageName) return null
        val currentVersionCode = pm.getAppLongVersionCode(provider.pkg)
        if (currentVersionCode < 0L) return null
        val cached = getCachedConfig(provider, currentVersionCode) ?: return null
        return when {
            cached.pkg != provider.pkg ||
                cached.versionCode != currentVersionCode ||
                (provider is ITargetedProviderProperties && cached.config.targetAuthorityFor(route.capability) != provider.targetAuthority) -> {
                MTLogK.d(this, "Cached provider config is stale for '${provider.authority}'; use ContentProvider until refresh.")
                null
            }

            cached.config.type !in route.providerTypes.values || route.capability !in cached.config.capabilities -> {
                MTLogK.d(this, "Provider config does not support '${route.path}' from '${provider.authority}'; use ContentProvider.")
                null
            }

            else -> cached
        }
    }

    private suspend fun getCachedConfig(provider: IProviderProperties, currentVersionCode: Long): CachedConfig? =
        entries[provider.authority] ?: mutex.withLock {
            entries[provider.authority]?.let { return@withLock it }
            val entity = dao.get(provider.authority) ?: return@withLock null
            if (entity.pkg != provider.pkg || entity.moduleVersionCode != currentVersionCode || entity.schemaVersion != ProviderConfig.SCHEMA_VERSION) {
                MTLogK.d(this, "Stored provider config is stale for '${provider.authority}'; use ContentProvider until refresh.")
                return@withLock null
            }
            val config = parseConfig(entity.configJson, provider.authority, listOf(provider)) ?: return@withLock null
            CachedConfig(entity.pkg, entity.moduleVersionCode, config).also { entries[provider.authority] = it }
        }

    private fun createRuntime(config: ProviderConfig): MTContentProvider {
        val provider = providerFactory(config.type)
        check(provider is ConfigurableProvider) { "Local provider is not configurable" }
        return provider.apply {
            configureProviderConfig(config)
            attachInfo(
                appContext,
                ProviderInfo().apply {
                    authority = config.authority
                    name = javaClass.name
                    packageName = appContext.packageName
                }
            )
        }
    }

    private suspend fun refresh(authority: String, providers: List<IProviderProperties>) {
        if (providers.isEmpty()) {
            dao.delete(authority)
            evict(authority)
            return
        }
        val previous = dao.get(authority)
        val previousPkg = entries[authority]?.pkg ?: previous?.pkg
        val ownerPkg = providers.firstOrNull { it.pkg == previousPkg }?.pkg
            ?: providers.first().pkg
        providers.map { it.pkg }
            .distinct()
            .filter { it != ownerPkg }
            .forEach { conflictingPkg ->
                MTLogK.w(this, "Provider authority '${authority.toShortAuthority()}' is owned by '$ownerPkg'; ignoring '$conflictingPkg'.")
            }
        val ownerProviders = providers.filter { it.pkg == ownerPkg }
        val installedProvider = if (ownerPkg != appContext.packageName) {
            pm.getInstalledProviderWithMetaData(ownerPkg, authority)
        } else {
            null
        }
        val expectedType = installedProvider?.name?.let(providerTypes::get)
        if (expectedType == null
            || !installedProvider.enabled
            || !pm.isAppEnabled(ownerPkg)
        ) {
            dao.delete(authority)
            evict(authority)
            return
        }
        val versionCode = pm.getAppLongVersionCode(ownerPkg)
        if (versionCode >= 0L
            && previous?.pkg == ownerPkg
            && previous.moduleVersionCode == versionCode
            && previous.schemaVersion == ProviderConfig.SCHEMA_VERSION
        ) {
            return // same owner, same version, same schema: no need to re-import config
        }
        // Never retain config from a different module version if importing its replacement fails.
        dao.delete(authority)
        evict(authority)
        if (versionCode < 0L) return // PackageManager already logged the missing package.
        importConfig(authority, ownerPkg, ownerProviders, versionCode, expectedType)
    }

    private suspend fun importConfig(
        authority: String,
        pkg: String,
        providers: List<IProviderProperties>,
        versionCode: Long,
        expectedType: String,
    ) {
        val configJson = readConfig(authority) ?: return
        val config = parseConfig(configJson, authority, providers) ?: return
        if (config.type != expectedType) {
            MTLogK.w(this, "Provider config type does not match the installed provider for '$authority'.")
            return
        }
        if (pm.getAppLongVersionCode(pkg) != versionCode || !pm.isAppEnabled(pkg)) {
            MTLogK.i(this, "Module changed while importing provider config for '$authority'; retry on next discovery.")
            return
        }
        dao.upsert(
            ProviderConfigEntity(
                authority = authority,
                pkg = pkg,
                moduleVersionCode = versionCode,
                schemaVersion = config.schemaVersion,
                configJson = config.toJson(),
            )
        )
        entries[authority] = CachedConfig(pkg, versionCode, config)
    }

    private fun readConfig(authority: String): String? {
        val uri = makeUri(authority, ProviderConfigContract.CONFIG_PATH)
        try {
            return appContext.contentResolver.query(uri, arrayOf(ProviderConfigContract.COLUMN_JSON), null, null, null)?.use { cursor ->
                if (cursor.count != 1 || !cursor.moveToFirst()) {
                    MTLogK.w(this, "Invalid provider config cursor for '$authority'.")
                    return null
                }
                cursor.getString(cursor.getColumnIndexOrThrow(ProviderConfigContract.COLUMN_JSON))
            }.also {
                if (it == null) MTLogK.d(this, "Provider config unavailable for '$authority'.")
            }
        } catch (_: SecurityException) {
            MTLogK.w(this, "Provider config permission denied for '$authority'.")
        } catch (_: IllegalArgumentException) {
            MTLogK.w(this, "Provider config query unsupported or invalid for '$authority'.")
        } catch (_: IllegalStateException) {
            MTLogK.w(this, "Provider config unavailable while querying '$authority'.")
        } catch (_: SQLiteException) {
            MTLogK.w(this, "Provider config cursor could not be read for '$authority'.")
        }
        return null
    }

    private fun parseConfig(configJson: String, authority: String, providers: List<IProviderProperties>): ProviderConfig? {
        try {
            val config = configJson.toConfig()
            if (config.schemaVersion != ProviderConfig.SCHEMA_VERSION || config.type !in providerTypes.values) {
                MTLogK.w(this, "Unsupported provider config schema or type for '$authority'.")
                return null
            }
            if (config.authority != authority || !matchesAnyProviderCapability(config, providers)) {
                MTLogK.w(this, "Provider config identity mismatch for '$authority'.")
                return null
            }
            decodeConfigParams(config)
            return config
        } catch (_: SerializationException) {
            // Serialization exceptions can include the original JSON, including secrets.
            MTLogK.w(this, "Invalid provider config JSON for '$authority'.")
        } catch (_: IllegalArgumentException) {
            MTLogK.w(this, "Invalid provider config fields for '$authority'.")
        }
        return null
    }

    private fun matchesAnyProviderCapability(config: ProviderConfig, providers: List<IProviderProperties>): Boolean {
        var hasMatchingProvider = false
        for (provider in providers) {
            val capability = providerCapability(provider)
            if (capability !in config.capabilities) continue
            if (provider is ITargetedProviderProperties && config.targetAuthorityFor(capability) != provider.targetAuthority) {
                return false
            }
            hasMatchingProvider = true
        }
        return hasMatchingProvider
    }

    private fun providerCapability(provider: IProviderProperties): @ProviderCapability String =
        when (provider) {
            is IPOIProviderProperties -> ProviderConfig.CAPABILITY_POI
            is NewsProviderProperties -> ProviderConfig.CAPABILITY_NEWS
            is StatusProviderProperties -> ProviderConfig.CAPABILITY_STATUS
            is ServiceUpdateProviderProperties -> ProviderConfig.CAPABILITY_SERVICE_UPDATE
            is VehicleLocationProviderProperties -> ProviderConfig.CAPABILITY_VEHICLE_LOCATION
            else -> throw IllegalArgumentException("Unsupported provider properties")
        }

    private fun decodeConfigParams(config: ProviderConfig) {
        when (config.type) {
            ProviderConfig.TYPE_GTFS_REAL_TIME -> sharedJson.decodeFromJsonElement<GtfsRealTimeConfig>(config.params)
            ProviderConfig.TYPE_GBFS -> sharedJson.decodeFromJsonElement<BikeStationConfig>(config.params)
            ProviderConfig.TYPE_NEXT_BUS -> sharedJson.decodeFromJsonElement<NextBusConfig>(config.params)
            ProviderConfig.TYPE_ONE_BUS_AWAY -> sharedJson.decodeFromJsonElement<OneBusAwayConfig>(config.params)
            ProviderConfig.TYPE_CLEVER_DEVICES -> sharedJson.decodeFromJsonElement<CleverDevicesConfig>(config.params)
            ProviderConfig.TYPE_INSTAGRAM -> sharedJson.decodeFromJsonElement<InstagramNewsConfig>(config.params)
            ProviderConfig.TYPE_RSS -> sharedJson.decodeFromJsonElement<RssNewsConfig>(config.params)
            ProviderConfig.TYPE_TWITTER -> sharedJson.decodeFromJsonElement<TwitterNewsConfig>(config.params)
            ProviderConfig.TYPE_YOUTUBE -> sharedJson.decodeFromJsonElement<YouTubeNewsConfig>(config.params)
            ProviderConfig.TYPE_REGINA_TRANSIT -> sharedJson.decodeFromJsonElement<ReginaTransitConfig>(config.params)
            ProviderConfig.TYPE_RTC_QUEBEC -> sharedJson.decodeFromJsonElement<RtcQuebecConfig>(config.params)
            ProviderConfig.TYPE_STM_INFO_API -> sharedJson.decodeFromJsonElement<StmInfoApiConfig>(config.params)
            ProviderConfig.TYPE_WINNIPEG_TRANSIT -> sharedJson.decodeFromJsonElement<WinnipegTransitConfig>(config.params)
        }
    }
}
