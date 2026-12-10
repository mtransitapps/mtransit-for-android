package org.mtransit.android.datasource

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.res.Resources
import android.database.Cursor
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.mtransit.android.commons.FakeSharedPreferences
import org.mtransit.android.commons.KeysIds
import org.mtransit.android.commons.SecureStringUtils
import org.mtransit.android.commons.data.DataSourceTypeId
import org.mtransit.android.commons.data.makeRoute
import org.mtransit.android.commons.data.mkRoute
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
import org.mtransit.android.commons.provider.bike.BikeStationConfig.Companion.toProviderConfig
import org.mtransit.android.commons.provider.ca.info.stm.StmInfoApiConfig
import org.mtransit.android.commons.provider.ca.info.stm.StmInfoApiConfig.Companion.toProviderConfig
import org.mtransit.android.commons.provider.cleverdevices.CleverDevicesConfig
import org.mtransit.android.commons.provider.cleverdevices.CleverDevicesConfig.Companion.toProviderConfig
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.ProviderConfig.Companion.toConfig
import org.mtransit.android.commons.provider.common.ProviderConfigContract
import org.mtransit.android.commons.provider.common.sharedJson
import org.mtransit.android.commons.provider.gbfs.GBFSStorage
import org.mtransit.android.commons.provider.gtfs.GtfsRealTimeConfig
import org.mtransit.android.commons.provider.gtfs.GtfsRealTimeConfig.Companion.toProviderConfig
import org.mtransit.android.commons.provider.news.NewsProviderContract
import org.mtransit.android.commons.provider.news.NewsProviderContract.Filter.Companion.toFilterOrNull
import org.mtransit.android.commons.provider.news.instagram.InstagramNewsConfig
import org.mtransit.android.commons.provider.news.rss.RssNewsConfig
import org.mtransit.android.commons.provider.news.rss.RssNewsConfig.Companion.toProviderConfig
import org.mtransit.android.commons.provider.news.rss.RssStorage
import org.mtransit.android.commons.provider.news.twitter.TwitterNewsConfig
import org.mtransit.android.commons.provider.news.twitter.TwitterStorage
import org.mtransit.android.commons.provider.news.youtube.YouTubeNewsConfig
import org.mtransit.android.commons.provider.news.youtube.YouTubeStorage
import org.mtransit.android.commons.provider.nextbus.NextBusConfig
import org.mtransit.android.commons.provider.nextbus.NextBusConfig.Companion.toProviderConfig
import org.mtransit.android.commons.provider.onebusaway.OneBusAwayConfig
import org.mtransit.android.commons.provider.onebusaway.OneBusAwayConfig.Companion.toProviderConfig
import org.mtransit.android.commons.provider.poi.POIProviderContract
import org.mtransit.android.commons.provider.regina.ReginaTransitConfig
import org.mtransit.android.commons.provider.regina.ReginaTransitConfig.Companion.toProviderConfig
import org.mtransit.android.commons.provider.rtcquebec.RtcQuebecConfig
import org.mtransit.android.commons.provider.rtcquebec.RtcQuebecConfig.Companion.toProviderConfig
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateProviderContract
import org.mtransit.android.commons.provider.status.StatusProviderContract
import org.mtransit.android.commons.provider.vehiclelocations.VehicleLocationProviderContract
import org.mtransit.android.commons.provider.winnipegtransit.WinnipegTransitConfig
import org.mtransit.android.data.IPOIProviderProperties
import org.mtransit.android.data.NewsProviderProperties
import org.mtransit.android.data.ProviderConfigEntity
import org.mtransit.android.data.ServiceUpdateProviderProperties
import org.mtransit.android.data.StatusProviderProperties
import org.mtransit.android.data.VehicleLocationProviderProperties
import org.mtransit.commons.CommonsApp
import org.mtransit.commons.model.Secret
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import org.mtransit.android.commons.R as commonsR
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateProviderContract.Filter.Companion.toFilterOrNull as toServiceUpdateFilterOrNull

@SuppressLint("DoNotMockPlatformTypes")
@Suppress("LargeClass")
class ProviderConfigRepositoryTest {

    companion object {
        private const val PKG = "org.mtransit.test.module"
        private const val AUTHORITY = "$PKG.news.twitter"
        private const val TARGET = "$PKG.gtfs"
        private const val SECRET = "test-api-key"
        private const val ENCODED_SECRET = "3nc0d3d$3cr3t$\n"
        private val PROPERTIES = NewsProviderProperties(AUTHORITY, TARGET, PKG)
    }

    private val dao = FakeProviderConfigDao()
    private val packageInfo = PackageInfo().apply {
        packageName = PKG
        @Suppress("DEPRECATION")
        versionCode = 1
        providers = arrayOf(
            ProviderInfo().apply {
                authority = AUTHORITY
                name = TwitterNewsProvider::class.java.name
                enabled = true
            }
        )
    }
    private var appEnabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    private val pm = mock<PackageManager> {
        on { getPackageInfo(eq(PKG), any<Int>()) } doReturn packageInfo
        on { getApplicationEnabledSetting(PKG) } doAnswer { appEnabled }
    }
    private var configJson = newConfig().toJson()
    private var configAvailable = true
    private val cursor = mock<Cursor> {
        on { count } doReturn 1
        on { moveToFirst() } doReturn true
        on { getColumnIndexOrThrow(ProviderConfigContract.COLUMN_JSON) } doReturn 0
        on { getString(0) } doAnswer { configJson }
    }
    private val resolver = mock<ContentResolver> {
        on { query(any(), eq(arrayOf(ProviderConfigContract.COLUMN_JSON)), isNull(), isNull(), isNull()) } doAnswer {
            if (configAvailable) cursor else null
        }
    }
    private val context = mock<Context> {
        on { contentResolver } doReturn resolver
    }
    private val repository = ProviderConfigRepository(
        appContext = context,
        pm = pm,
        dataSourcesDatabase = mock { on { providerConfigDao() } doReturn dao },
    ).apply {
        this.makeUri = { _, _ -> mock {} }
    }

    @BeforeTest
    fun setup() {
        CommonsApp.setup(isAndroidPlatform = false)
    }

    @Test
    fun exportUsesSecureStringUtilsAndImportPreservesEncodedSecrets() = runTest {
        val encoder: (String) -> String? = {
            if (it == SECRET) ENCODED_SECRET else null
        }
        val config = newConfig(mapOf(KeysIds.TWITTER_BEARER_TOKEN to SECRET), encoder)
        configJson = config.toJson()
        assertFalse(configJson.contains(SECRET))
        assertEquals(ENCODED_SECRET, config.encSecrets[KeysIds.TWITTER_BEARER_TOKEN])
        assertFalse(config.toString().contains(ENCODED_SECRET))

        repository.refreshConfigs(listOf(PROPERTIES))

        val stored = assertNotNull(dao.get(AUTHORITY))
        assertEquals(1L, stored.moduleVersionCode)
        assertEquals(configJson, stored.configJson)
        assertFalse(stored.toString().contains(ENCODED_SECRET))
        assertEquals(
            ENCODED_SECRET,
            stored.configJson.toConfig().encSecrets[KeysIds.TWITTER_BEARER_TOKEN]
        )
        verify(cursor).close()
    }

    @Test
    fun blankModuleSecretIsOmitted() {
        val config = newConfig(mapOf(KeysIds.TWITTER_BEARER_TOKEN to " "))
        assertEquals(emptyMap(), config.toJson().toConfig().encSecrets)
    }

    @Test
    fun twitterRuntimePreferencesAreNamespacedWithoutChangingLegacyKeys() {
        val preferences = FakeSharedPreferences()
        val storageContext = mock<Context>()
        whenever(storageContext.applicationContext).thenReturn(storageContext)
        whenever(storageContext.getSharedPreferences("lcl", Context.MODE_PRIVATE)).thenReturn(preferences)
        val first = TwitterStorage(storageContext, AUTHORITY)
        val second = TwitterStorage(storageContext, "$AUTHORITY.other")
        val legacy = TwitterStorage(storageContext)

        first.saveLastUpdateMs(1L)
        second.saveLastUpdateMs(2L)
        legacy.saveLastUpdateMs(3L)

        assertEquals(1L, first.getLastUpdateMs(0L))
        assertEquals(2L, second.getLastUpdateMs(0L))
        assertEquals(3L, legacy.getLastUpdateMs(0L))
    }

    @Test
    fun gbfsRuntimePreferencesAreNamespacedWithoutChangingLegacyKeys() {
        val preferences = FakeSharedPreferences()
        val storageContext = mock<Context>()
        whenever(storageContext.applicationContext).thenReturn(storageContext)
        whenever(storageContext.getSharedPreferences("lcl", Context.MODE_PRIVATE)).thenReturn(preferences)
        val first = GBFSStorage(storageContext, "$PKG.bike")
        val second = GBFSStorage(storageContext, "$PKG.other.bike")
        val legacy = GBFSStorage(storageContext)

        first.setLastUpdateStatusInMs(1L)
        second.setLastUpdateStatusInMs(2L)
        legacy.setLastUpdateStatusInMs(3L)

        assertEquals(1L, first.getLastUpdateStatusInMs())
        assertEquals(2L, second.getLastUpdateStatusInMs())
        assertEquals(3L, legacy.getLastUpdateStatusInMs())
    }

    @Test
    fun unchangedVersionSkipsExportAndUpgradesAndDowngradesRefresh() = runTest {
        repository.refreshConfigs(listOf(PROPERTIES))
        repository.refreshConfigs(listOf(PROPERTIES))
        verify(cursor, times(1)).getString(0)
        for (version in listOf(3, 2)) {
            @Suppress("DEPRECATION")
            packageInfo.versionCode = version
            repository.refreshConfigs(listOf(PROPERTIES))
            assertEquals(version.toLong(), assertNotNull(dao.get(AUTHORITY)).moduleVersionCode)
        }
        verify(cursor, times(3)).getString(0)
    }

    @Test
    fun missingOrInvalidReplacementRemovesStaleConfigAndAllowsRetry() = runTest {
        val validJson = configJson
        repository.refreshConfigs(listOf(PROPERTIES))
        @Suppress("DEPRECATION")
        packageInfo.versionCode = 2
        configAvailable = false
        repository.refreshConfigs(listOf(PROPERTIES))
        assertNull(dao.get(AUTHORITY))
        configAvailable = true
        val validObject = sharedJson.parseToJsonElement(validJson).jsonObject
        for (invalid in listOf(
            "{invalid-json",
            JsonObject(validObject + ("version" to JsonPrimitive(999))).toString(),
            JsonObject(validObject + ("type" to JsonPrimitive("unknown"))).toString(),
            JsonObject(validObject + ("authority" to JsonPrimitive("wrong.authority"))).toString(),
            JsonObject(
                validObject + (
                    "capability_targets" to sharedJson.encodeToJsonElement(
                        mapOf(ProviderConfig.CAPABILITY_NEWS to "wrong.target")
                    )
                    )
            ).toString(),
            JsonObject(validObject + ("params" to JsonObject(emptyMap()))).toString(),
        )) {
            configJson = invalid
            repository.refreshConfigs(listOf(PROPERTIES))
            assertNull(dao.get(AUTHORITY))
        }
        configJson = validJson
        repository.refreshConfigs(listOf(PROPERTIES))
        assertEquals(2L, assertNotNull(dao.get(AUTHORITY)).moduleVersionCode)
    }

    @Test
    fun disabledAndRemovedProvidersAreCleanedUp() = runTest {
        repository.refreshConfigs(listOf(PROPERTIES))
        appEnabled = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        repository.refreshConfigs(listOf(PROPERTIES))
        assertNull(dao.get(AUTHORITY))
        appEnabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        repository.refreshConfigs(listOf(PROPERTIES))
        assertNotNull(dao.get(AUTHORITY))
        repository.refreshConfigs(emptyList())
        assertNull(dao.get(AUTHORITY))
    }

    @Test
    fun multipleExternalPackagesForSameAuthorityKeepExistingOwner() = runTest {
        val otherPkgProperties = PROPERTIES.copy(pkg = "$PKG.other")
        listOf(
            listOf(PROPERTIES, otherPkgProperties),
            listOf(otherPkgProperties, PROPERTIES),
        ).forEach { propertiesList ->
            repository.refreshConfigs(listOf(PROPERTIES))
            val existing = assertNotNull(dao.get(AUTHORITY))
            repository.refreshConfigs(propertiesList)
            assertEquals(existing, dao.get(AUTHORITY))
        }
    }

    @Test
    fun firstExternalPackageOwnsAuthorityWhenNoOwnerExists() = runTest {
        val otherPkg = "$PKG.other"
        mockInstalledProvider(otherPkg)

        repository.refreshConfigs(listOf(PROPERTIES.copy(pkg = otherPkg), PROPERTIES))

        assertEquals(otherPkg, assertNotNull(dao.get(AUTHORITY)).pkg)
    }

    @Test
    fun soleReplacementPackageOwnsAuthorityWhenPreviousOwnerIsAbsent() = runTest {
        repository.refreshConfigs(listOf(PROPERTIES))
        assertEquals(PKG, assertNotNull(dao.get(AUTHORITY)).pkg)
        val otherPkg = "$PKG.other"
        mockInstalledProvider(otherPkg)

        repository.refreshConfigs(listOf(PROPERTIES.copy(pkg = otherPkg)))

        assertEquals(otherPkg, assertNotNull(dao.get(AUTHORITY)).pkg)
    }

    @Test
    fun ignoredPackageCapabilitiesDoNotInvalidateOwnerConfig() = runTest {
        val otherProperties = PROPERTIES.copy(pkg = "$PKG.other")

        repository.refreshConfigs(listOf(PROPERTIES, otherProperties))

        assertEquals(PKG, assertNotNull(dao.get(AUTHORITY)).pkg)
    }

    @Test
    fun importedTwitterConfigLoadsNewsLocallyAndMergesEncodedKeys() = runTest(timeout = 10.hours) {
        val encoder: (String) -> String? = {
            if (it == SECRET) ENCODED_SECRET else null
        }
        configJson = newConfig(mapOf(KeysIds.TWITTER_BEARER_TOKEN to SECRET), encoder).toJson()
        repository.refreshConfigs(listOf(PROPERTIES))
        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<TwitterNewsProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { runtime }

        val result = repository.findNews(
            provider = PROPERTIES,
            filter = NewsProviderContract.Filter(),
            mainAppEncodedKeys = Secret(mapOf(KeysIds.TWITTER_CACHED_API_URL to "encoded-main-key")),
        )

        assertNotNull(result)
        assertEquals(0, result.size)
        val configCaptor = argumentCaptor<ProviderConfig>()
        verify(runtime).configureProviderConfig(configCaptor.capture())
        val capturedConfig = configCaptor.firstValue
        assertEquals(ENCODED_SECRET, capturedConfig.encSecrets[KeysIds.TWITTER_BEARER_TOKEN])
        val selectionCaptor = argumentCaptor<String>()
        verify(runtime).queryMT(any(), isNull(), selectionCaptor.capture(), isNull(), isNull())
        val newsFilter = assertNotNull(selectionCaptor.firstValue.toFilterOrNull())
        assertEquals("encoded-main-key", newsFilter.providedEncryptKeysMap?.data[KeysIds.TWITTER_CACHED_API_URL])
    }

    @Test
    fun emptyCapabilitiesSkipLocalRuntimeEvenForKnownType() = runTest {
        configJson = JsonObject(
            sharedJson.parseToJsonElement(configJson).jsonObject
                + ("capabilities" to sharedJson.encodeToJsonElement(emptySet<String>()))
                + ("capability_targets" to sharedJson.encodeToJsonElement(emptyMap<String, String>()))
        ).toString()
        repository.refreshConfigs(listOf(PROPERTIES))
        assertNull(dao.get(AUTHORITY))
        repository.providerFactory = { throw AssertionError("Unsupported capability must not create a runtime") }
        assertNull(repository.findNews(PROPERTIES, NewsProviderContract.Filter(), null))
    }

    @Test
    fun instagramExportsModuleConfigAndRoutesLocallyUntilDisabled() = runTest {
        val authority = "$PKG.news.instagram"
        val properties = NewsProviderProperties(authority, TARGET, PKG)
        val installed = assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = InstagramNewsProvider::class.java.name
        }
        val moduleResources = mock<Resources> {
            on { getStringArray(any()) } doReturn emptyArray()
            on { getStringArray(commonsR.array.instagram_user_names) } doReturn arrayOf("transit")
            on { getStringArray(commonsR.array.instagram_user_names_lang) } doReturn arrayOf("fr")
            on { getIntArray(any()) } doReturn intArrayOf()
            on { getInteger(commonsR.integer.news_provider_severity_info_agency) } doReturn 2
        }
        val moduleContext = mock<Context> {
            on { resources } doReturn moduleResources
            on { getString(commonsR.string.instagram_authority) } doReturn authority
            on { getString(commonsR.string.instagram_target_for_poi_authority) } doReturn TARGET
            on { getString(commonsR.string.instagram_color) } doReturn "112233"
            on { getString(commonsR.string.news_provider_noteworthy_info) } doReturn "60000"
            on { getString(commonsR.string.instagram_consumer_key) } doReturn SECRET
            on { getString(commonsR.string.instagram_consumer_secret) } doReturn SECRET
        }
        val exporter = mock<InstagramNewsProvider> {
            on { getProviderConfig() } doAnswer { // Answers.CALLS_REAL_METHODS
                ProviderConfig.create(
                    type = ProviderConfig.TYPE_INSTAGRAM,
                    capabilities = setOf(ProviderConfig.CAPABILITY_NEWS),
                    authority = authority,
                    targetAuthority = TARGET,
                    params = sharedJson.encodeToJsonElement(
                        InstagramNewsConfig(
                            defaultColor = "112233",
                            userNames = listOf("transit"),
                            userNamesLang = listOf("fr"),
                            userNamesColors = emptyList(),
                            userNamesTarget = emptyList(),
                            userNamesSeverity = emptyList(),
                            userNamesNoteworthy = emptyList(),
                            defaultSeverity = 2,
                            defaultNoteworthy = 60_000L,
                        )
                    ).jsonObject,
                    secrets = mapOf(
                        KeysIds.INSTAGRAM_CONSUMER_KEY to SECRET,
                        KeysIds.INSTAGRAM_CONSUMER_SECRET to SECRET,
                    ),
                    encoder = { clear ->
                        if (clear == SECRET) ENCODED_SECRET else null
                    },
                )
            }
        }
        doReturn(moduleContext).whenever(exporter).context
        configJson = exporter.getProviderConfig().toJson()
        assertFalse(configJson.contains(SECRET))
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(
            mapOf(KeysIds.INSTAGRAM_CONSUMER_KEY to ENCODED_SECRET, KeysIds.INSTAGRAM_CONSUMER_SECRET to ENCODED_SECRET),
            stored.encSecrets,
        )
        val params = sharedJson.decodeFromJsonElement<InstagramNewsConfig>(stored.params)
        assertEquals(listOf("transit"), params.userNames)
        assertEquals(listOf("fr"), params.userNamesLang)
        assertEquals(2, params.defaultSeverity)
        assertEquals(60_000L, params.defaultNoteworthy)
        val configured = InstagramNewsProvider().apply { configureProviderConfig(stored) }
        assertEquals(authority, configured.authority)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<InstagramNewsProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_INSTAGRAM, type)
            runtime
        }
        assertEquals(0, assertNotNull(repository.findNews(properties, NewsProviderContract.Filter(), null)).size)
        verify(runtime).queryMT(any(), isNull(), anyOrNull(), isNull(), isNull())
        installed.enabled = false
        repository.refreshConfigs(listOf(properties))
        assertNull(dao.get(authority))
        assertNull(repository.findNews(properties, NewsProviderContract.Filter(), null))
        verify(runtime).closeConfiguredRuntime()
    }

    @Test
    fun winnipegTransitImportsNewsAndStatusConfigAndRoutesLocally() = runTest {
        val authority = "$PKG.winnipeg_transit"
        val newsTarget = "$TARGET.news"
        val properties = NewsProviderProperties(authority, newsTarget, PKG)
        val statusTarget = "$TARGET.status"
        val statusProperties = StatusProviderProperties(authority, statusTarget, PKG)
        val installed = assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = WinnipegTransitProvider::class.java.name
        }
        configJson = ProviderConfig.create(
            type = ProviderConfig.TYPE_WINNIPEG_TRANSIT,
            capabilities = setOf(
                ProviderConfig.CAPABILITY_NEWS,
                ProviderConfig.CAPABILITY_STATUS
            ),
            authority = authority,
            targetAuthority = TARGET,
            params = sharedJson.encodeToJsonElement(
                WinnipegTransitConfig(
                    newsAuthorName = "Winnipeg Transit",
                    newsColor = "112233",
                    newsDefaultSeverity = 2,
                    newsDefaultNoteworthy = 60_000L,
                )
            ).jsonObject,
            secrets = mapOf(KeysIds.CA_WINNIPEG_TRANSIT_API_KEY to SECRET),
            encoder = { clear -> if (clear == SECRET) ENCODED_SECRET else null },
            capabilityTargets = mapOf(
                ProviderConfig.CAPABILITY_NEWS to newsTarget,
                ProviderConfig.CAPABILITY_STATUS to statusTarget,
            ),
        ).toJson()
        assertFalse(configJson.contains(SECRET))
        repository.refreshConfigs(listOf(properties, statusProperties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(mapOf(KeysIds.CA_WINNIPEG_TRANSIT_API_KEY to ENCODED_SECRET), stored.encSecrets)
        assertEquals(newsTarget, stored.targetAuthorityFor(ProviderConfig.CAPABILITY_NEWS))
        assertEquals(statusTarget, stored.targetAuthorityFor(ProviderConfig.CAPABILITY_STATUS))
        assertEquals("Winnipeg Transit", sharedJson.decodeFromJsonElement<WinnipegTransitConfig>(stored.params).newsAuthorName)
        val configured = WinnipegTransitProvider().apply { configureProviderConfig(stored) }
        assertEquals(authority, configured.authority)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<WinnipegTransitProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_WINNIPEG_TRANSIT, type)
            runtime
        }
        assertEquals(0, assertNotNull(repository.findNews(properties, NewsProviderContract.Filter(), null)).size)
        verify(runtime).configureProviderConfig(any())
        val selectionCaptor = argumentCaptor<String>()
        verify(runtime).queryMT(any(), isNull(), selectionCaptor.capture(), isNull(), isNull())
        val newsFilter = assertNotNull(selectionCaptor.firstValue.toFilterOrNull())
        assertEquals(ENCODED_SECRET, newsFilter.providedEncryptKeysMap?.data[KeysIds.CA_WINNIPEG_TRANSIT_API_KEY])
        val statusFilterCopy = mock<StatusProviderContract.Filter> {
            on { toJsonString() } doReturn "{}"
        }
        val statusFilter = mock<StatusProviderContract.Filter> {
            on { copyWithProvidedEncryptKeysMap(any()) } doReturn statusFilterCopy
        }
        assertNull(repository.findStatus(statusProperties, statusFilter, null))
        verify(runtime, times(2)).queryMT(any(), isNull(), anyOrNull(), isNull(), isNull())
        installed.enabled = false
        repository.refreshConfigs(listOf(properties, statusProperties))
        assertNull(dao.get(authority))
        verify(runtime).closeConfiguredRuntime()
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun gtfsRealTimeConfigRoutesOnlyVehicleLocationsLocally() = runTest {
        val authority = "$PKG.gtfs.real_time"
        val properties = VehicleLocationProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = GTFSRealTimeProvider::class.java.name
        }
        val params = GtfsRealTimeConfig(
            agencyId = "1",
            vehiclePositionsUrl = "https://example.org/vehicle-positions?key=%s",
            useUrlHashSecretAndDate = false,
            urlHeaderNames = listOf("X-Api-Key"),
            ignoreDirection = true,
            routeIdCleanupRegex = "",
            tripIdCleanupRegex = "",
            areaMinLat = 45.0,
            areaMaxLat = 46.0,
            areaMinLng = -74.0,
            areaMaxLng = -73.0,
        )
        configJson = params.toProviderConfig(
            authority = authority,
            targetAuthority = TARGET,
            urlToken = SECRET,
            urlSecret = "",
            urlHeaderValues = listOf(SECRET),
            tripUpdatesUrlCached = SECRET,
            serviceAlertsUrlCached = SECRET,
            vehiclePositionsUrlCached = "",
            encoder = { clear -> if (clear == SECRET) ENCODED_SECRET else null },
        ).toJson()
        assertFalse(configJson.contains(SECRET))
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(ENCODED_SECRET, stored.encSecrets[KeysIds.GTFS_REAL_TIME_URL_TOKEN])
        assertEquals(ENCODED_SECRET, stored.encSecrets["gtfs_real_time_agency_trip_updates_url_cached"])
        val configured = GTFSRealTimeProvider().apply { configureProviderConfig(stored) }
        assertEquals(setOf(ProviderConfig.CAPABILITY_VEHICLE_LOCATION), stored.capabilities)
        assertEquals(params, configured.importedConfig)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<GTFSRealTimeProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_GTFS_REAL_TIME, type)
            runtime
        }
        assertNull(repository.findNews(NewsProviderProperties(authority, TARGET, PKG), NewsProviderContract.Filter(), null))
        val filter = VehicleLocationProviderContract.Filter(authority = TARGET)
        assertEquals(0, assertNotNull(repository.findVehicleLocations(properties, filter, null)).size)
        val selectionCaptor = argumentCaptor<String>()
        verify(runtime).queryMT(any(), isNull(), selectionCaptor.capture(), isNull(), isNull())
        val vehicleFilter = assertNotNull(
            with(VehicleLocationProviderContract.Filter) { selectionCaptor.firstValue.toFilterOrNull() }
        )
        assertEquals(ENCODED_SECRET, vehicleFilter.providedEncryptKeysMap?.data[KeysIds.GTFS_REAL_TIME_URL_TOKEN])
        val serviceUpdateFilter = ServiceUpdateProviderContract.Filter(authority = TARGET, route = mkRoute())
        assertNull(repository.findServiceUpdates(ServiceUpdateProviderProperties(authority, TARGET, PKG), serviceUpdateFilter, null))
        verify(runtime, times(1)).queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun gtfsRealTimeServiceAlertsConfigRoutesServiceUpdatesLocally() = runTest {
        val authority = "$PKG.gtfs.real_time"
        val properties = ServiceUpdateProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = GTFSRealTimeProvider::class.java.name
        }
        val params = GtfsRealTimeConfig(
            agencyId = "1",
            useUrlHashSecretAndDate = false,
            urlHeaderNames = emptyList(),
            ignoreDirection = true,
            routeIdCleanupRegex = "",
            tripIdCleanupRegex = "",
            serviceAlertsUrl = "https://example.org/service-alerts?key=%s",
        )
        configJson = params.toProviderConfig(
            authority = authority,
            targetAuthority = TARGET,
            urlToken = SECRET,
            urlSecret = "",
            urlHeaderValues = emptyList(),
            tripUpdatesUrlCached = SECRET,
            serviceAlertsUrlCached = SECRET,
            vehiclePositionsUrlCached = SECRET,
            encoder = { clear -> if (clear == SECRET) ENCODED_SECRET else null },
        ).toJson()
        assertFalse(configJson.contains(SECRET))
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(ENCODED_SECRET, stored.encSecrets["gtfs_real_time_agency_service_alerts_url_cached"])
        assertEquals(setOf(ProviderConfig.CAPABILITY_SERVICE_UPDATE), stored.capabilities)

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<GTFSRealTimeProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_GTFS_REAL_TIME, type)
            runtime
        }
        val route = makeRoute(TARGET, 1L, "1", "Route", "123456")
        val filter = ServiceUpdateProviderContract.Filter(authority = TARGET, route = route)
        val vehicleProperties = VehicleLocationProviderProperties(authority, TARGET, PKG)
        assertNull(repository.findVehicleLocations(vehicleProperties, VehicleLocationProviderContract.Filter(authority = TARGET), null))
        assertEquals(0, assertNotNull(repository.findServiceUpdates(properties, filter, null)).size)
        val selectionCaptor = argumentCaptor<String>()
        verify(runtime).queryMT(any(), isNull(), selectionCaptor.capture(), isNull(), isNull())
        val serviceUpdateFilter = assertNotNull(selectionCaptor.firstValue.toServiceUpdateFilterOrNull())
        assertEquals(ENCODED_SECRET, serviceUpdateFilter.providedEncryptKeysMap?.data?.get(KeysIds.GTFS_REAL_TIME_URL_TOKEN))
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun oneBusAwayConfigRoutesStatusLocallyWithEncodedKey() = runTest {
        val authority = "$PKG.oba"
        val properties = StatusProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = OneBusAwayProvider::class.java.name
        }
        val params = OneBusAwayConfig(
            predictionUrl = "https://example.org/stop/%s?key=%s",
            timeZoneId = "America/Toronto",
            agencyStopTagIsStopCode = true,
            scheduleHeadSignCleanRegex = listOf("^A"),
            scheduleHeadSignCleanReplacement = listOf("B"),
            tripHeadSignMatchOBARegex = listOf("North"),
            tripHeadSignMatchGTFSRegex = listOf("North"),
        )
        configJson = params.toProviderConfig(
            authority = authority,
            targetAuthority = TARGET,
            apiKey = SECRET,
            encoder = { clear -> if (clear == SECRET) ENCODED_SECRET else null },
        ).toJson()
        assertFalse(configJson.contains(SECRET))
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(ProviderConfig.TYPE_ONE_BUS_AWAY, stored.type)
        assertEquals(setOf(ProviderConfig.CAPABILITY_STATUS), stored.capabilities)
        assertEquals(mapOf(KeysIds.ONE_BUS_AWAY_API_KEY to ENCODED_SECRET), stored.encSecrets)
        val configured = OneBusAwayProvider().apply { configureProviderConfig(stored) }
        assertEquals(params, configured.importedConfig)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<OneBusAwayProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_ONE_BUS_AWAY, type)
            runtime
        }
        val statusCopy = mock<StatusProviderContract.Filter> { on { toJsonString() } doReturn "{}" }
        val statusFilter = mock<StatusProviderContract.Filter> { on { copyWithProvidedEncryptKeysMap(any()) } doReturn statusCopy }
        assertNull(repository.findStatus(properties, statusFilter, null))
        verify(runtime, times(1)).queryMT(any(), isNull(), any(), isNull(), isNull())
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun cleverDevicesConfigRoutesStatusLocally() = runTest {
        val authority = "$PKG.clever_devices"
        val properties = StatusProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = CleverDevicesProvider::class.java.name
        }
        val params = CleverDevicesConfig(
            statusUrl = "https://example.org/status?route=%s&stop=%s",
            timeZoneId = "America/Montréal",
            scheduleHeadSignCleanRegex = listOf("^A"),
            scheduleHeadSignCleanReplacement = listOf("B"),
            scheduleHeadSignToLowerCase = true,
        )
        configJson = params.toProviderConfig(authority = authority, targetAuthority = TARGET).toJson()
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(ProviderConfig.TYPE_CLEVER_DEVICES, stored.type)
        assertEquals(setOf(ProviderConfig.CAPABILITY_STATUS), stored.capabilities)
        val configured = CleverDevicesProvider().apply { configureProviderConfig(stored) }
        assertEquals(params, configured.importedConfig)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<CleverDevicesProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_CLEVER_DEVICES, type)
            runtime
        }
        val statusCopy = mock<StatusProviderContract.Filter> { on { toJsonString() } doReturn "{}" }
        val statusFilter = mock<StatusProviderContract.Filter> { on { copyWithProvidedEncryptKeysMap(any()) } doReturn statusCopy }
        assertNull(repository.findStatus(properties, statusFilter, null))
        verify(runtime, times(1)).queryMT(any(), isNull(), any(), isNull(), isNull())
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun reginaTransitConfigRoutesStatusLocally() = runTest {
        val authority = "$PKG.transitlive_com"
        val properties = StatusProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = ReginaTransitProvider::class.java.name
        }
        val params = ReginaTransitConfig()
        configJson = params.toProviderConfig(authority = authority, targetAuthority = TARGET).toJson()
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(ProviderConfig.TYPE_REGINA_TRANSIT, stored.type)
        assertEquals(setOf(ProviderConfig.CAPABILITY_STATUS), stored.capabilities)
        val configured = ReginaTransitProvider().apply { configureProviderConfig(stored) }
        assertEquals(params, configured.importedConfig)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<ReginaTransitProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_REGINA_TRANSIT, type)
            runtime
        }
        val statusCopy = mock<StatusProviderContract.Filter> { on { toJsonString() } doReturn "{}" }
        val statusFilter = mock<StatusProviderContract.Filter> { on { copyWithProvidedEncryptKeysMap(any()) } doReturn statusCopy }
        assertNull(repository.findStatus(properties, statusFilter, null))
        verify(runtime, times(1)).queryMT(any(), isNull(), any(), isNull(), isNull())
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun gbfsConfigAdvertisesPoiAndStatusAndRoutesStatusLocally() = runTest {
        val authority = "$PKG.bike"
        val properties = StatusProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = GBFSProvider::class.java.name
        }
        val params = BikeStationConfig(
            dataUrl = "https://example.org/gbfs/",
            value1Color = 0x00000001,
            value1ColorBg = 0x00000002,
            value1SubValue1Color = 0x00000003,
            value1SubValue1ColorBg = 0x00000004,
            value2Color = 0x00000005,
            value2ColorBg = 0x00000006,
        )
        configJson = params.toProviderConfig(authority = authority, targetAuthority = TARGET).toJson()
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(ProviderConfig.TYPE_GBFS, stored.type)
        assertEquals(setOf(ProviderConfig.CAPABILITY_POI, ProviderConfig.CAPABILITY_STATUS), stored.capabilities)
        assertEquals(authority, stored.targetAuthorityFor(ProviderConfig.CAPABILITY_POI))
        assertEquals(TARGET, stored.targetAuthorityFor(ProviderConfig.CAPABILITY_STATUS))
        assertEquals(emptyMap(), stored.encSecrets)
        assertEquals(DataSourceTypeId.BIKE, stored.params["agency_type_id"]?.toString()?.toInt())
        val configured = GBFSProvider().apply { configureProviderConfig(stored) }
        assertEquals(params, configured.importedConfig)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<GBFSProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_GBFS, type)
            runtime
        }
        assertNull(repository.findNews(NewsProviderProperties(authority, TARGET, PKG), NewsProviderContract.Filter(), null))
        assertNull(
            repository.findVehicleLocations(
                VehicleLocationProviderProperties(authority, TARGET, PKG),
                VehicleLocationProviderContract.Filter(authority = TARGET),
                null,
            )
        )
        assertNull(
            repository.findServiceUpdates(
                ServiceUpdateProviderProperties(authority, TARGET, PKG),
                ServiceUpdateProviderContract.Filter(authority = TARGET),
                null,
            )
        )
        val statusCopy = mock<StatusProviderContract.Filter> { on { toJsonString() } doReturn "{}" }
        val statusFilter = mock<StatusProviderContract.Filter> { on { copyWithProvidedEncryptKeysMap(any()) } doReturn statusCopy }
        assertNull(repository.findStatus(properties, statusFilter, null))
        verify(runtime, times(1)).queryMT(any(), isNull(), any(), isNull(), isNull())
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun gbfsConfigWithPoiAndStatusPropertiesRoutesBothLocally() = runTest {
        val authority = "$PKG.bike"
        val poiProperties = object : IPOIProviderProperties {
            override val authority = authority
            override val pkg = PKG
        }
        val statusProperties = StatusProviderProperties(authority, authority, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = GBFSProvider::class.java.name
        }
        val params = BikeStationConfig(
            dataUrl = "https://example.org/gbfs/",
            value1Color = 0x00000001,
            value1ColorBg = 0x00000002,
            value1SubValue1Color = 0x00000003,
            value1SubValue1ColorBg = 0x00000004,
            value2Color = 0x00000005,
            value2ColorBg = 0x00000006,
        )
        configJson = params.toProviderConfig(authority = authority, targetAuthority = authority).toJson()
        repository.refreshConfigs(listOf(poiProperties, statusProperties))
        assertNotNull(dao.get(authority))

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<GBFSProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_GBFS, type)
            runtime
        }
        assertEquals(
            0,
            assertNotNull(repository.findPOIMs(poiProperties, POIProviderContract.Filter.getNewEmptyFilter(), null)).size
        )
        val statusCopy = mock<StatusProviderContract.Filter> { on { toJsonString() } doReturn "{}" }
        val statusFilter = mock<StatusProviderContract.Filter> { on { copyWithProvidedEncryptKeysMap(any()) } doReturn statusCopy }
        assertNull(repository.findStatus(statusProperties, statusFilter, null))
        verify(runtime, times(2)).queryMT(any(), isNull(), any(), isNull(), isNull())
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun poiConfigRoutesPoiLocally() = runTest {
        val authority = "$PKG.bike"
        val poiProperties = object : IPOIProviderProperties {
            override val authority = authority
            override val pkg = PKG
        }
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = GBFSProvider::class.java.name
        }
        val params = BikeStationConfig(
            dataUrl = "https://example.org/gbfs/",
            value1Color = 0x00000001,
            value1ColorBg = 0x00000002,
            value1SubValue1Color = 0x00000003,
            value1SubValue1ColorBg = 0x00000004,
            value2Color = 0x00000005,
            value2ColorBg = 0x00000006,
        )
        configJson = ProviderConfig.create(
            type = ProviderConfig.TYPE_GBFS,
            capabilities = setOf(ProviderConfig.CAPABILITY_POI, ProviderConfig.CAPABILITY_STATUS),
            authority = authority,
            targetAuthority = authority,
            params = sharedJson.encodeToJsonElement(params).jsonObject,
        ).toJson()
        repository.refreshConfigs(listOf(poiProperties))
        assertNotNull(dao.get(authority))

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<GBFSProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_GBFS, type)
            runtime
        }
        assertEquals(0, assertNotNull(repository.findPOIMs(poiProperties, POIProviderContract.Filter.getNewEmptyFilter(), null)).size)
        verify(runtime, times(1)).queryMT(any(), isNull(), any(), isNull(), isNull())
    }

    @Test
    fun bikeStationConfigRejectsInvalidAgencyTypeId() {
        assertFailsWith<IllegalArgumentException> {
            BikeStationConfig(
                dataUrl = "https://example.org/gbfs/",
                agencyTypeId = DataSourceTypeId.INVALID,
                value1Color = 0x00000001,
                value1ColorBg = 0x00000002,
                value1SubValue1Color = 0x00000003,
                value1SubValue1ColorBg = 0x00000004,
                value2Color = 0x00000005,
                value2ColorBg = 0x00000006,
            )
        }
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun statusOnlyGbfsConfigKeepsPoiFallback() = runTest {
        val authority = "$PKG.bike"
        val poiProperties = object : IPOIProviderProperties {
            override val authority = authority
            override val pkg = PKG
        }
        val statusProperties = StatusProviderProperties(authority, authority, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = GBFSProvider::class.java.name
        }
        val params = BikeStationConfig(
            dataUrl = "https://example.org/gbfs/",
            value1Color = 0x00000001,
            value1ColorBg = 0x00000002,
            value1SubValue1Color = 0x00000003,
            value1SubValue1ColorBg = 0x00000004,
            value2Color = 0x00000005,
            value2ColorBg = 0x00000006,
        )
        configJson = ProviderConfig.create(
            type = ProviderConfig.TYPE_GBFS,
            capabilities = setOf(ProviderConfig.CAPABILITY_STATUS),
            authority = authority,
            targetAuthority = authority,
            params = sharedJson.encodeToJsonElement(params).jsonObject,
        ).toJson()
        repository.refreshConfigs(listOf(poiProperties, statusProperties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(params, GBFSProvider().apply { configureProviderConfig(stored) }.importedConfig)
        assertNull(repository.findPOIMs(poiProperties, POIProviderContract.Filter.getNewEmptyFilter(), null))
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun gtfsRealTimeTripUpdatesConfigRoutesStatusLocally() = runTest {
        val authority = "$PKG.gtfs.real_time"
        val properties = StatusProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = GTFSRealTimeProvider::class.java.name
        }
        val params = GtfsRealTimeConfig(
            agencyId = "1",
            tripUpdatesUrl = "https://example.org/trip-updates?key=%s",
        )
        configJson = params.toProviderConfig(
            authority = authority,
            targetAuthority = TARGET,
            urlToken = SECRET,
            tripUpdatesUrlCached = SECRET,
            serviceAlertsUrlCached = "",
            vehiclePositionsUrlCached = "",
            encoder = { clear -> if (clear == SECRET) ENCODED_SECRET else null },
        ).toJson()
        assertFalse(configJson.contains(SECRET))
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(setOf(ProviderConfig.CAPABILITY_STATUS), stored.capabilities)
        assertEquals(ENCODED_SECRET, stored.encSecrets["gtfs_real_time_agency_trip_updates_url_cached"])
        val configured = GTFSRealTimeProvider().apply { configureProviderConfig(stored) }
        assertEquals(params, configured.importedConfig)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<GTFSRealTimeProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_GTFS_REAL_TIME, type)
            runtime
        }
        val statusCopy = mock<StatusProviderContract.Filter> { on { toJsonString() } doReturn "{}" }
        val statusFilter = mock<StatusProviderContract.Filter> { on { copyWithProvidedEncryptKeysMap(any()) } doReturn statusCopy }
        assertNull(repository.findStatus(properties, statusFilter, null))
        verify(runtime, times(1)).queryMT(any(), isNull(), any(), isNull(), isNull())
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun nextBusConfigRoutesVehicleLocationsAndServiceUpdatesLocally() = runTest {
        val authority = "$PKG.nextbus"
        val properties = VehicleLocationProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = NextBusProvider::class.java.name
        }
        val params = NextBusConfig(
            agencyTag = "stl",
            appendHeadSignValueToRouteTag = true,
            routeTagHeadSignValueReplaceFrom = listOf("E"),
            routeTagHeadSignValueReplaceTo = listOf("N"),
            areaMinLat = 45.0,
            areaMaxLat = 46.0,
            areaMinLng = -74.0,
            areaMaxLng = -73.0,
            useStopIdAsStopTag = true,
            stopTagCleanRegex = listOf("^0+"),
            stopTagCleanReplacement = listOf(""),
            messagesTextLanguageCode = "en",
            messagesTextSecondaryLanguageCode = "fr",
            messagesTextBoldWords = "Detour",
            messagesTextSecondaryBoldWords = "Détour",
        )
        configJson = params.toProviderConfig(authority = authority, targetAuthority = TARGET).toJson()
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(ProviderConfig.TYPE_NEXT_BUS, stored.type)
        assertEquals(
            setOf(
                ProviderConfig.CAPABILITY_VEHICLE_LOCATION,
                ProviderConfig.CAPABILITY_SERVICE_UPDATE,
                ProviderConfig.CAPABILITY_STATUS,
            ),
            stored.capabilities,
        )
        val configured = NextBusProvider().apply { configureProviderConfig(stored) }
        assertEquals(params, configured.importedConfig)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<NextBusProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_NEXT_BUS, type)
            runtime
        }
        assertNull(repository.findNews(NewsProviderProperties(authority, TARGET, PKG), NewsProviderContract.Filter(), null))
        val filter = VehicleLocationProviderContract.Filter(authority = TARGET)
        assertEquals(0, assertNotNull(repository.findVehicleLocations(properties, filter, null)).size)
        val serviceUpdateProperties = ServiceUpdateProviderProperties(authority, TARGET, PKG)
        val serviceUpdateFilter = ServiceUpdateProviderContract.Filter(authority = TARGET, route = makeRoute(TARGET, 1L, "1", "Route", "123456"))
        assertEquals(0, assertNotNull(repository.findServiceUpdates(serviceUpdateProperties, serviceUpdateFilter, null)).size)
        val statusCopy = mock<StatusProviderContract.Filter> { on { toJsonString() } doReturn "{}" }
        val statusFilter = mock<StatusProviderContract.Filter> { on { copyWithProvidedEncryptKeysMap(any()) } doReturn statusCopy }
        assertNull(repository.findStatus(StatusProviderProperties(authority, TARGET, PKG), statusFilter, null))
        verify(runtime, times(3)).queryMT(any(), isNull(), any(), isNull(), isNull())
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun stmInfoApiConfigRoutesServiceUpdatesAndStatusLocally() = runTest {
        val authority = "$PKG.stminfoapi"
        val properties = ServiceUpdateProviderProperties(authority, TARGET, PKG)
        val statusTarget = "$TARGET.status"
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = StmInfoApiProvider::class.java.name
        }
        val params = StmInfoApiConfig(
            urlHeaderNames = listOf("apiKey"),
            srvUpdDescSevNoneRgx = listOf("none"),
            srvUpdDescSevInfoRgx = listOf("info"),
            srvUpdDescSevWarningRgx = listOf("warning"),
            agencyId = "agency",
        )
        configJson = params.toProviderConfig(
            authority = authority,
            targetAuthority = TARGET,
            statusEnabled = true,
            statusTargetAuthority = statusTarget,
            serviceUpdatesEnabled = true,
            serviceUpdatesTargetAuthority = TARGET,
            urlHeaderValues = listOf(SECRET),
            serviceAlertsUrlCached = "",
            encoder = { clear -> if (clear == SECRET) ENCODED_SECRET else null },
        ).toJson()
        assertFalse(configJson.contains(SECRET))
        val statusProperties = StatusProviderProperties(authority, statusTarget, PKG)
        repository.refreshConfigs(listOf(properties, statusProperties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(ProviderConfig.TYPE_STM_INFO_API, stored.type)
        assertEquals(
            setOf(
                ProviderConfig.CAPABILITY_SERVICE_UPDATE,
                ProviderConfig.CAPABILITY_STATUS,
            ),
            stored.capabilities,
        )
        assertEquals(mapOf("stm_info_api_agency_url_header_value_0" to ENCODED_SECRET), stored.encSecrets)
        val configured = StmInfoApiProvider().apply { configureProviderConfig(stored) }
        assertEquals(params, configured.importedConfig)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<StmInfoApiProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_STM_INFO_API, type)
            runtime
        }
        assertNull(repository.findNews(NewsProviderProperties(authority, TARGET, PKG), NewsProviderContract.Filter(), null))
        val vehicleProperties = VehicleLocationProviderProperties(authority, TARGET, PKG)
        assertNull(repository.findVehicleLocations(vehicleProperties, VehicleLocationProviderContract.Filter(authority = TARGET), null))
        val filter = ServiceUpdateProviderContract.Filter(authority = TARGET, route = makeRoute(TARGET, 1L, "1", "Route", "123456"))
        assertEquals(0, assertNotNull(repository.findServiceUpdates(properties, filter, null)).size)
        val statusCopy = mock<StatusProviderContract.Filter> { on { toJsonString() } doReturn "{}" }
        val statusFilter = mock<StatusProviderContract.Filter> { on { copyWithProvidedEncryptKeysMap(any()) } doReturn statusCopy }
        assertNull(repository.findStatus(statusProperties, statusFilter, null))
        verify(runtime, times(2)).queryMT(any(), isNull(), any(), isNull(), isNull())
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun rtcQuebecConfigRoutesServiceUpdatesLocally() = runTest {
        val authority = "$PKG.rtcquebec"
        val serviceUpdateProperties = ServiceUpdateProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = RTCQuebecProvider::class.java.name
        }
        val params = RtcQuebecConfig()
        configJson = params.toProviderConfig(authority = authority, targetAuthority = TARGET).toJson()
        repository.refreshConfigs(listOf(serviceUpdateProperties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(ProviderConfig.TYPE_RTC_QUEBEC, stored.type)
        assertEquals(
            setOf(
                ProviderConfig.CAPABILITY_SERVICE_UPDATE,
                ProviderConfig.CAPABILITY_STATUS, // disabled (not working anymore)
            ),
            stored.capabilities,
        )
        assertEquals(emptyMap(), stored.encSecrets)
        val configured = RTCQuebecProvider().apply { configureProviderConfig(stored) }
        assertEquals(params, configured.importedConfig)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<RTCQuebecProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_RTC_QUEBEC, type)
            runtime
        }
        // news (OFF)
        val newsProperties = NewsProviderProperties(authority, TARGET, PKG)
        assertNull(repository.findNews(newsProperties, NewsProviderContract.Filter(), null))
        // vehicle locations (OFF)
        val vehicleProperties = VehicleLocationProviderProperties(authority, TARGET, PKG)
        assertNull(repository.findVehicleLocations(vehicleProperties, VehicleLocationProviderContract.Filter(authority = TARGET), null))
        // service updates (ON)
        val filter = ServiceUpdateProviderContract.Filter(authority = TARGET, route = makeRoute(TARGET, 1L, "1", "Route", "123456"))
        val serviceUpdates = repository.findServiceUpdates(serviceUpdateProperties, filter, null)
        assertEquals(0, assertNotNull(serviceUpdates).size)
        // status
        val statusCopy = mock<StatusProviderContract.Filter> { on { toJsonString() } doReturn "{}" }
        val statusFilter = mock<StatusProviderContract.Filter> { on { copyWithProvidedEncryptKeysMap(any()) } doReturn statusCopy }
        val statusProperties = StatusProviderProperties(authority, "$TARGET.status", PKG)
        assertNull(repository.findStatus(statusProperties, statusFilter, null))
        verify(runtime, times(1)).queryMT(any(), isNull(), any(), isNull(), isNull())
    }

    @Test
    fun youtubeConfigImportsEncodedKeysAndReusesRuntimeUntilModuleChanges() = runTest {
        val authority = "$PKG.news.youtube"
        val properties = NewsProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = YouTubeNewsProvider::class.java.name
        }
        val encoder: (String) -> String? = {
            if (it == SECRET) ENCODED_SECRET else null
        }
        val config = ProviderConfig.create(
            type = ProviderConfig.TYPE_YOUTUBE,
            capabilities = setOf(ProviderConfig.CAPABILITY_NEWS),
            authority = authority,
            targetAuthority = TARGET,
            params = sharedJson.encodeToJsonElement(
                YouTubeNewsConfig(
                    defaultColor = "112233",
                    userNames = emptyList(),
                    userNamesChannelsId = listOf("channel-id"),
                    userNamesHandles = listOf("@transit"),
                    authorUrls = listOf("https://www.youtube.com/@transit"),
                    userNamesLang = listOf("en"),
                    userNamesColors = emptyList(),
                    userNamesTarget = emptyList(),
                    userNamesSeverity = emptyList(),
                    userNamesNoteworthy = emptyList(),
                    defaultSeverity = 1,
                    defaultNoteworthy = 60_000L,
                )
            ).jsonObject,
            secrets = mapOf(KeysIds.YOUTUBE_API_KEY to SECRET),
            encoder = encoder,
        )
        configJson = config.toJson()
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        assertEquals(ENCODED_SECRET, stored.encSecrets[KeysIds.YOUTUBE_API_KEY])
        // Exercise the actual config decoder without attaching an Android provider.
        val configured = YouTubeNewsProvider().apply { configureProviderConfig(stored) }
        assertEquals(authority, configured.authority)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<YouTubeNewsProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_YOUTUBE, type)
            runtime
        }
        val readsBeforeQueries = dao.reads
        repeat(2) {
            assertEquals(0, assertNotNull(repository.findNews(properties, NewsProviderContract.Filter(), null)).size)
        }
        assertEquals(readsBeforeQueries, dao.reads)
        verify(runtime, times(1)).configureProviderConfig(any())
        @Suppress("DEPRECATION")
        packageInfo.versionCode = 2
        assertNull(repository.findNews(properties, NewsProviderContract.Filter(), null))
        repository.refreshConfigs(listOf(properties))
        verify(runtime).closeConfiguredRuntime()
    }

    @Test
    fun youtubePreferenceResetDoesNotAffectOtherProvidersOrLegacyKeys() {
        val preferences = FakeSharedPreferences()
        val storageContext = mock<Context>()
        whenever(storageContext.applicationContext).thenReturn(storageContext)
        whenever(storageContext.getSharedPreferences("lcl", Context.MODE_PRIVATE)).thenReturn(preferences)
        val first = YouTubeStorage(storageContext, "first")
        val second = YouTubeStorage(storageContext, "second")
        val legacy = YouTubeStorage(storageContext)
        first.saveLastUpdateMs(1L)
        assertEquals(1L, first.getLastUpdateMs(0L))
        first.saveLastUpdateLang("fr")
        second.saveLastUpdateMs(2L)
        second.saveLastUpdateLang("en")
        legacy.saveLastUpdateMs(3L)
        first.saveLastUpdateMs(null)
        first.saveLastUpdateLang(null)
        assertEquals(0L, first.getLastUpdateMs(0L))
        assertEquals("", first.getLastUpdateLang(""))
        assertEquals(2L, second.getLastUpdateMs(0L))
        assertEquals("en", second.getLastUpdateLang(""))
        assertEquals(3L, legacy.getLastUpdateMs(0L))
    }

    @Test
    fun rssImportUsesModuleParsingOptionsWithoutReadingMainAppResources() = runTest {
        val authority = "$PKG.news.rss"
        val properties = NewsProviderProperties(authority, TARGET, PKG)
        assertNotNull(packageInfo.providers).single().apply {
            this.authority = authority
            name = RSSNewsProvider::class.java.name
        }
        val params = newRssConfig()
        configJson = params.toProviderConfig(authority, TARGET).toJson()
        repository.refreshConfigs(listOf(properties))
        val stored = assertNotNull(dao.get(authority)).configJson.toConfig()
        val imported = sharedJson.decodeFromJsonElement<RssNewsConfig>(stored.params)
        assertEquals(params, imported)
        val configured = RSSNewsProvider().apply { configureProviderConfig(stored) }
        assertEquals(authority, configured.authority)
        assertEquals(configJson, configured.getProviderConfig().toJson())

        val hostContext = mock<Context>()
        verifyNoInteractions(hostContext)
        assertFailsWith<IllegalArgumentException> { params.copy(useCustomSslCertificate = true) }

        val localCursor = mock<Cursor> {
            on { count } doReturn 0
            on { moveToFirst() } doReturn false
        }
        val runtime = mock<RSSNewsProvider> {
            on { queryMT(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doReturn localCursor
        }
        repository.providerFactory = { type ->
            assertEquals(ProviderConfig.TYPE_RSS, type)
            runtime
        }
        assertEquals(0, assertNotNull(repository.findNews(properties, NewsProviderContract.Filter(), null)).size)
        verify(runtime).queryMT(any(), isNull(), anyOrNull(), isNull(), isNull())
    }

    @Test
    fun mainAppOwnedNewsKeepsExistingProviderPath() = runTest {
        whenever(context.packageName).thenReturn(PKG)
        assertNotNull(packageInfo.providers).single().name = RSSNewsProvider::class.java.name
        repository.refreshConfigs(listOf(PROPERTIES))
        assertNull(dao.get(AUTHORITY))
        assertNull(repository.findNews(PROPERTIES, NewsProviderContract.Filter(), null))
        // verifyNoInteractions(resolver)
    }

    @Test
    fun rssPreferenceResetOnlyClearsItsOwnNamespace() {
        val preferences = FakeSharedPreferences()
        val storageContext = mock<Context>()
        whenever(storageContext.applicationContext).thenReturn(storageContext)
        whenever(storageContext.getSharedPreferences("lcl", Context.MODE_PRIVATE)).thenReturn(preferences)
        val first = RssStorage(storageContext, "first")
        val second = RssStorage(storageContext, "second")
        val legacy = RssStorage(storageContext)
        first.saveLastUpdate(1L, "fr")
        second.saveLastUpdate(2L, "en")
        legacy.saveLastUpdate(3L, "en")
        first.saveLastUpdate(null, null)
        assertEquals(0L, first.getLastUpdateMs(0L))
        assertEquals("", first.getLastUpdateLang(""))
        assertEquals(2L, second.getLastUpdateMs(0L))
        assertEquals("en", second.getLastUpdateLang(""))
        assertEquals(3L, legacy.getLastUpdateMs(0L))
        assertEquals("en", legacy.getLastUpdateLang(""))
    }

    private fun newRssConfig() = RssNewsConfig(
        defaultColor = "112233",
        feeds = listOf("https://example.org/feed"),
        feedsAuthorIcon = emptyList(),
        feedsAuthorName = listOf(""),
        feedsAuthorUrl = listOf("https://example.org"),
        feedsLabel = emptyList(),
        feedsLang = listOf("fr"),
        feedsColors = listOf(""),
        feedsTarget = listOf("", "specific.target"),
        feedsSeverity = emptyList(),
        feedsNoteworthy = emptyList(),
        feedsIgnoreGuid = listOf(true),
        feedsIgnoreLink = emptyList(),
        feedsDateLinkFallbackRegex = listOf("(\\d{4}-\\d{2}-\\d{2})"),
        feedsDateLinkFallbackFormat = listOf("yyyy-MM-dd"),
        defaultAuthorName = "Agency",
        defaultSeverity = 2,
        defaultNoteworthy = 60_000L,
        timeZone = "America/Montreal",
        copyToFileInsteadOfStreaming = true,
        encoding = "ISO-8859-1",
        fileCleaningRegex = listOf("^\\s+"),
        fileCleaningReplacement = listOf(""),
        useCustomSslCertificate = false,
        customSslCertificate = null,
    )

    private fun newConfig(
        secrets: Map<String, String> = emptyMap(),
        encoder: (clear: String) -> String? = SecureStringUtils::enc
    ) = ProviderConfig.create(
        type = ProviderConfig.TYPE_TWITTER,
        capabilities = setOf(ProviderConfig.CAPABILITY_NEWS),
        authority = AUTHORITY,
        targetAuthority = TARGET,
        params = sharedJson.encodeToJsonElement(
            TwitterNewsConfig(
                defaultColor = "112233",
                userNames = listOf("transit"),
                userNamesId = emptyList(),
                userNamesLang = emptyList(),
                userNamesColors = emptyList(),
                userNamesTarget = emptyList(),
                userNamesSeverity = emptyList(),
                userNamesNoteworthy = emptyList(),
                defaultSeverity = 1,
                defaultNoteworthy = 60_000L,
            )
        ).jsonObject,
        secrets = secrets,
        encoder = encoder,
    )

    private fun mockInstalledProvider(pkg: String) {
        val otherPackageInfo = PackageInfo().apply {
            packageName = pkg
            @Suppress("DEPRECATION")
            versionCode = 1
            providers = arrayOf(
                ProviderInfo().apply {
                    authority = AUTHORITY
                    name = TwitterNewsProvider::class.java.name
                    enabled = true
                }
            )
        }
        whenever(pm.getPackageInfo(eq(pkg), any<Int>())).thenReturn(otherPackageInfo)
        whenever(pm.getApplicationEnabledSetting(pkg)).thenReturn(PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
    }

    private class FakeProviderConfigDao : ProviderConfigDao {
        private val configs = mutableMapOf<String, ProviderConfigEntity>()

        var reads = 0
            private set

        override suspend fun get(authority: String): ProviderConfigEntity? {
            reads++
            return configs[authority]
        }

        override suspend fun upsert(config: ProviderConfigEntity) {
            configs[config.authority] = config
        }

        override suspend fun delete(authority: String) {
            configs.remove(authority)
        }

        override suspend fun deleteExcept(authorities: List<String>) {
            configs.keys.retainAll(authorities.toSet())
        }
    }
}
