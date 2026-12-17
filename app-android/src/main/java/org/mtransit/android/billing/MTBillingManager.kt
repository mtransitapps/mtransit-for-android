package org.mtransit.android.billing

import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.distinctUntilChanged
import androidx.lifecycle.map
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingConfig
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.GetBillingConfigParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mtransit.android.common.repository.LocalPreferenceRepository
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.pref.liveData
import org.mtransit.android.commons.pref.liveDataN
import org.mtransit.android.ui.view.common.IActivity
import org.mtransit.android.ui.view.common.MediatorLiveData2
import org.mtransit.android.util.SystemSettingManager
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * DEBUG: `adb shell setprop log.tag.BillingClient VERBOSE`
 */
@Singleton
class MTBillingManager(
    @ApplicationContext appContext: Context,
    private val lclPrefRepository: LocalPreferenceRepository,
    private val ioDispatcher: CoroutineDispatcher,
) : MTLogK.Loggable,
    PurchasesUpdatedListener, // purchases updated
    IBillingManager {

    @Inject
    constructor(
        @ApplicationContext appContext: Context,
        lclPrefRepository: LocalPreferenceRepository,
    ) : this(
        appContext = appContext,
        lclPrefRepository = lclPrefRepository,
        ioDispatcher = Dispatchers.IO,
    )

    companion object {
        private val LOG_TAG: String = MTBillingManager::class.java.simpleName

        private const val LOG_COMPLETE_DETAILS = false
        // private const val LOG_COMPLETE_DETAILS = true // DEBUG

        private const val AVOID_REFRESH_PURCHASES = false
        // private const val AVOID_REFRESH_PURCHASES = true

        private const val PREF_KEY_HAS_BILLING_CONFIG = "pBillingConfig"
        private val PREF_KEY_HAS_BILLING_CONFIG_DEFAULT: Boolean? = null

        private const val PREF_KEY_SUBS_PRODUCT_ID = "pSubscription"
        private const val PREF_KEY_SUBS_PRODUCT_ID_NONE = ""
        private val PREF_KEY_SUBS_PRODUCT_ID_UNKNOWN: String? = null
        private val PREF_KEY_SUBS_PRODUCT_ID_DEFAULT: String? = PREF_KEY_SUBS_PRODUCT_ID_UNKNOWN

        private const val PREF_KEY_SUBS_ERROR = "pSubscriptionError"
        private const val PREF_KEY_SUBS_ERROR_DEFAULT = false

        private val OVERRIDE_CURRENT_SUBS_PRODUCT_ID: String? = null
        // private val OVERRIDE_CURRENT_SUBS_PRODUCT_ID: String? = "f_monthly_subscription_1".takeIf { org.mtransit.android.commons.Constants.DEBUG } // DEBUG

        private const val BILLING_CLIENT_RESPONSE_CODE_UNKNOWN = 999
    }

    override fun getLogTag() = LOG_TAG

    private val billingClientResponseCodeAtomic = AtomicInteger(BILLING_CLIENT_RESPONSE_CODE_UNKNOWN)
    private var billingClientResponseCode: Int?
        get() = billingClientResponseCodeAtomic.get().takeIf { it != BILLING_CLIENT_RESPONSE_CODE_UNKNOWN }
        set(value) = billingClientResponseCodeAtomic.set(value ?: BILLING_CLIENT_RESPONSE_CODE_UNKNOWN)
    private val billingClientConnected: Boolean? get() = billingClientResponseCode?.let { it == BillingResponseCode.OK }

    private val billingClient = BillingClient.newBuilder(appContext)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .enablePrepaidPlans()
                .build()
        )
        .enableAutoServiceReconnection()
        .build()

    private val subsError: LiveData<Boolean> by lazy {
        lclPrefRepository.pref.liveData(
            PREF_KEY_SUBS_ERROR, PREF_KEY_SUBS_ERROR_DEFAULT
        ).distinctUntilChanged()
    }

    private fun setSubError(error: Boolean = false) {
        lclPrefRepository.pref.edit {
            putBoolean(PREF_KEY_SUBS_ERROR, error)
        }
    }

    override val currentSubsProductId: LiveData<String?> by lazy {
        OVERRIDE_CURRENT_SUBS_PRODUCT_ID?.let { return@lazy MutableLiveData(it) }
        lclPrefRepository.pref.liveDataN(
            PREF_KEY_SUBS_PRODUCT_ID, PREF_KEY_SUBS_PRODUCT_ID_DEFAULT
        ).distinctUntilChanged()
    }

    override suspend fun getCachedHasSubscription() =
        getCachedCurrentSubsProductId()?.isNotEmpty()

    override suspend fun getCachedCurrentSubsProductId(): String? = withContext(ioDispatcher) {
        OVERRIDE_CURRENT_SUBS_PRODUCT_ID?.let { return@withContext it }
        lclPrefRepository.pref.getString(
            PREF_KEY_SUBS_PRODUCT_ID, PREF_KEY_SUBS_PRODUCT_ID_DEFAULT
        )
    }

    override val hasSubscription: LiveData<Boolean?> by lazy {
        this.currentSubsProductId.map { it?.isNotBlank() }
    }

    override val hasSubscriptionOrNoError: LiveData<Boolean?> by lazy {
        MediatorLiveData2(this.hasSubscription, this.subsError)
            .map { (hasSubs, hasError) ->
                hasSubs ?: if (hasError == true) false else null
            }
    }

    private val isUsingFirebaseTestLab: Boolean by lazy {
        SystemSettingManager.isUsingFirebaseTestLab(appContext)
    }

    private val fullDemoMode = MutableLiveData<Boolean?>()

    override fun setFullDemoMode(newFullDemoMode: Boolean) {
        fullDemoMode.postValue(newFullDemoMode)
    }

    override val showPaidFeatures: LiveData<Boolean> by lazy {
        MediatorLiveData2(this.hasSubscription, this.fullDemoMode)
            .map { (hasSubscription, fullDemoMode) ->
                showingPaidFeatures(hasSubscription, fullDemoMode)
            }
    }

    private fun showingPaidFeatures(hasSubscription: Boolean?, fullDemoMode: Boolean? = this.fullDemoMode.value) =
        (hasSubscription == true && !isUsingFirebaseTestLab)
            || fullDemoMode == true
    // || (org.mtransit.android.commons.Constants.DEBUG && org.mtransit.android.BuildConfig.DEBUG) // DEBUG

    private val _availableProductIdsWithDetails = MutableLiveData<Map<String, ProductDetails>>()

    override val availableProductIdsWithDetails = _availableProductIdsWithDetails

    init {
        startConnection()
        currentSubsProductId.observeForever { } // SINGLETON
        hasSubscription.observeForever { } // SINGLETON
        showPaidFeatures.observeForever { } // SINGLETON
    }

    private fun startConnection() {
        MTLogK.d(this, "startConnection()")
        billingClientResponseCode = BILLING_CLIENT_RESPONSE_CODE_UNKNOWN // unknown
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingServiceDisconnected() {
                MTLogK.d(this@MTBillingManager, "onBillingServiceDisconnected()")
                billingClientResponseCode = BillingResponseCode.SERVICE_DISCONNECTED // enableAutoServiceReconnection() will retry automatically
            }

            override fun onBillingSetupFinished(billingResult: BillingResult) {
                MTLogK.d(this@MTBillingManager, "onBillingSetupFinished(${billingResult.toStringPlus(short = true)})")
                billingClientResponseCode = billingResult.responseCode
                if (billingResult.responseCode == BillingResponseCode.OK) {
                    setSubError(false)
                    queryAvailableProductDetails()
                    queryPurchases()
                    queryUserBillingConfig()
                } else {
                    MTLogK.w(this@MTBillingManager, "Billing setup NOT successful! ${billingResult.responseCode}: ${billingResult.debugMessage}")
                    setSubError(true)
                }
            }
        })
    }

    /**
     * Receives purchase updates from in-app purchase flows.
     * Note: canceled/suspended-but-still-valid subscriptions may not appear here;
     * call queryPurchases() to refresh authoritative state when needed.
     */
    override fun onPurchasesUpdated(billingResult: BillingResult, purchases: List<Purchase>?) {
        MTLogK.d(this, "onPurchasesUpdated(${billingResult.toStringPlus(short = true)}, ${purchases?.size})")
        MTLogK.i(this, "onPurchasesUpdated() > purchases [${purchases?.size}]: ${purchases?.flatMap { it.productsList }?.joinToString { it.productId }}.")
        if (LOG_COMPLETE_DETAILS) {
            purchases?.forEach {
                MTLogK.d(this, "onPurchasesUpdated() > - purchase: ${it.toStringPlus(short = true)}")
            }
        }
        when (billingResult.responseCode) {
            BillingResponseCode.OK -> {
                if (purchases?.isNotEmpty() == true) {
                    processPurchases(purchases) // handle new/updated purchases
                } else {
                    queryPurchases() // query all valid purchases again
                }
            }

            BillingResponseCode.USER_CANCELED -> {
                MTLogK.d(this, "onPurchasesUpdated: User canceled the purchase")
            }

            BillingResponseCode.ITEM_ALREADY_OWNED -> {
                MTLogK.d(this, "onPurchasesUpdated: The user already owns this item")
            }

            BillingResponseCode.DEVELOPER_ERROR -> {
                MTLogK.w(
                    this,
                    "onPurchasesUpdated: Developer error means that Google Play " +
                        "does not recognize the configuration. If you are just getting started, " +
                        "make sure you have configured the application correctly in the " +
                        "Google Play Console. The product ID must match and the APK you " +
                        "are using must be signed with release keys."
                )
            }

            else -> {
                MTLogK.w(this, "Error while updating purchases! ${billingResult.responseCode}: ${billingResult.debugMessage}")
            }
        }
    }

    override fun refreshAvailableSubscriptions() {
        MTLogK.d(this, "refreshAvailableSubscriptions()")
        queryAvailableProductDetails()
    }

    private fun queryAvailableProductDetails() {
        if (!billingClient.isReady) {
            MTLogK.d(this, "queryAvailableProductDetails() > SKIP (billing client NOT ready)")
            return // DO NOTHING (enableAutoServiceReconnection() will retry automatically)
        }
        if (billingClientResponseCode == BillingResponseCode.BILLING_UNAVAILABLE) {
            MTLogK.d(this, "queryAvailableProductDetails() > SKIP (billing NOT available)")
            return
        }
        billingClient.queryProductDetailsAsync(
            QueryProductDetailsParams.newBuilder()
                .setProductList(
                    IBillingManager.ALL_VALID_SUBSCRIPTIONS.map { productId ->
                        QueryProductDetailsParams.Product.newBuilder()
                            .setProductType(ProductType.SUBS)
                            .setProductId(productId)
                            .build()
                    }
                ).build()
        ) { billingResult, productDetailsResult ->
            MTLogK.d(this, "onProductDetailsResponse(${billingResult.toStringPlus(short = true)}, ${productDetailsResult.productDetailsList.size})")
            if (!LOG_COMPLETE_DETAILS) {
                productDetailsResult.productDetailsList.let {
                    MTLogK.i(
                        this,
                        "onProductDetailsResponse() > product IDs [${it.size}]: ${it.joinToString { productDetails -> productDetails.productId }}."
                    )
                }
            }
            when (billingResult.responseCode) {
                BillingResponseCode.OK -> {
                    _availableProductIdsWithDetails.postValue(
                        productDetailsResult.productDetailsList.associateBy { productDetails ->
                            if (LOG_COMPLETE_DETAILS) {
                                MTLogK.d(this, "onProductDetailsResponse() > - product details: ${productDetails.toStringPlus(short = true)}")
                            }
                            productDetails.productId
                        }
                            .also { postedValue ->
                                MTLogK.d(this, "onProductDetailsResponse() > found ${postedValue.size} product details")
                            }
                    )
                }

                BillingResponseCode.SERVICE_DISCONNECTED,
                BillingResponseCode.SERVICE_UNAVAILABLE,
                BillingResponseCode.BILLING_UNAVAILABLE,
                BillingResponseCode.ITEM_UNAVAILABLE,
                BillingResponseCode.DEVELOPER_ERROR,
                BillingResponseCode.ERROR -> {
                    MTLogK.w(this, "Error while fetching product details! ${billingResult.responseCode}: ${billingResult.debugMessage}")
                }

                BillingResponseCode.USER_CANCELED,
                BillingResponseCode.FEATURE_NOT_SUPPORTED,
                BillingResponseCode.ITEM_ALREADY_OWNED,
                BillingResponseCode.ITEM_NOT_OWNED -> {
                    MTLogK.e(this, "Unexpected error while fetching product details! ${billingResult.responseCode}: ${billingResult.debugMessage}")
                }

                else ->
                    MTLogK.e(
                        this@MTBillingManager,
                        "Unknown error while fetching product details! ${billingResult.responseCode}: ${billingResult.debugMessage}"
                    )
            }
        }
    }

    override fun refreshPurchases() {
        MTLogK.d(this, "refreshPurchases()")
        MTLogK.d(
            this,
            "refreshPurchases() > billing client (ready:${billingClient.isReady}|connected:${this.billingClientConnected}), subs? ${this.hasSubscription.value}"
        )
        @Suppress("SimplifyBooleanWithConstants")
        if (AVOID_REFRESH_PURCHASES && this.billingClient.isReady && this.billingClientConnected == true && this.hasSubscription.value != null) {
            MTLogK.d(this, "refreshPurchases() > SKIP (client ready & connected, current subscription status known)")
            return
        }
        queryPurchases()
    }

    private fun queryPurchases() {
        MTLogK.d(this, "queryPurchases()")
        if (!billingClient.isReady) {
            MTLogK.d(this, "queryPurchases() > SKIP (billing client NOT ready)")
            return // DO NOTHING (enableAutoServiceReconnection() will retry automatically)
        }
        if (billingClientResponseCode == BillingResponseCode.BILLING_UNAVAILABLE) {
            MTLogK.d(this, "queryPurchases() > SKIP (billing NOT available)")
            return
        }
        billingClient.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder()
                .setProductType(ProductType.SUBS)
                .build()
        ) { billingResult, purchasesList -> // These will receive all active purchases (incl. canceled still valid)
            MTLogK.d(this, "onQueryPurchasesResponse(${billingResult.toStringPlus(short = true)}, ${purchasesList.size})")
            MTLogK.i(
                this,
                "onQueryPurchasesResponse() > purchases [${purchasesList.size}]: ${
                    purchasesList.flatMap { it.productsList }.joinToString { it.productId }
                }."
            )
            if (LOG_COMPLETE_DETAILS) {
                purchasesList.forEach {
                    MTLogK.d(this, "onQueryPurchasesResponse() > - purchase: ${it.toStringPlus(short = true)}")
                }
            }
            if (billingResult.responseCode == BillingResponseCode.OK) {
                processPurchases(purchasesList)
            } else {
                MTLogK.w(this, "Error while querying purchases! ${billingResult.responseCode}: ${billingResult.debugMessage}")
                handlePurchasesError()
            }
        }
    }

    private fun processPurchases(purchasesList: List<Purchase>) {
        MTLogK.d(this, "processPurchases(${purchasesList.size})")
        purchasesList
            .filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
            .filter { !it.isAcknowledged }
            .forEach { purchase ->
                acknowledgePurchase(purchase.purchaseToken)
            }
        val purchasedProduct = purchasesList
            .filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
            .flatMap { it.productsList }
            .firstOrNull { it.productId.isNotEmpty() }
            ?.productId
            ?: PREF_KEY_SUBS_PRODUCT_ID_NONE
        setCurrentSubscription(purchasedProduct)
    }

    private fun acknowledgePurchase(purchaseToken: String) {
        billingClient.acknowledgePurchase(
            AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchaseToken)
                .build()
        ) { billingResult ->
            MTLogK.d(this, "onAcknowledgePurchaseResponse(${billingResult.toStringPlus(short = true)})")
            if (billingResult.responseCode != BillingResponseCode.OK) {
                MTLogK.w(this, "Error while acknowledging purchase! ${billingResult.responseCode}: ${billingResult.debugMessage}")
            }
        }
    }

    private fun handlePurchasesError() {
        MTLogK.w(this, "handlePurchasesError()")
        val cachedProductId = this.lclPrefRepository.pref.getString(PREF_KEY_SUBS_PRODUCT_ID, PREF_KEY_SUBS_PRODUCT_ID_DEFAULT)
        if (cachedProductId != PREF_KEY_SUBS_PRODUCT_ID_UNKNOWN) return // keep cached subscription value
        setCurrentSubscription(PREF_KEY_SUBS_PRODUCT_ID_NONE) // assume no subscription until successful purchases fetched
    }

    private fun setCurrentSubscription(productId: String) {
        MTLogK.d(this, "setCurrentSubscription($productId)")
        MTLogK.d(this, "setCurrentSubscription() > this.currentSubsProductId.value: ${this.currentSubsProductId.value}.")
        if (this.currentSubsProductId.value == productId) return // same
        this.lclPrefRepository.pref.edit {
            putString(PREF_KEY_SUBS_PRODUCT_ID, productId)
        }
        MTLogK.d(this, "setCurrentSubscription() > this.currentSubsProductId.value: $productId.")
    }

    override fun launchBillingFlow(activity: IActivity, productId: String): Boolean {
        MTLogK.d(this, "launchBillingFlow($productId)")
        val productDetails = _availableProductIdsWithDetails.value?.get(productId) ?: run {
            MTLogK.w(this, "Could not find ProductDetails to make purchase.")
            return false
        }
        return launchBillingFlow(activity, productDetails)
    }

    private fun launchBillingFlow(activity: IActivity, productDetails: ProductDetails): Boolean {
        val theActivity = activity.activity ?: run {
            MTLogK.w(this, "Could not find activity to make purchase.")
            return false
        }

        val offerToken = productDetails.subscriptionOfferDetails?.getOrNull(IBillingManager.OFFER_DETAILS_IDX)?.offerToken ?: run {
            MTLogK.w(this, "Could not find offer token for '${productDetails.productId}' purchase.")
            return false
        }
        val productDetailsParamsList = listOf(
            BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(productDetails)
                .setOfferToken(offerToken)
                .build()
        )
        val billingResult = billingClient.launchBillingFlow( // results delivered > onPurchasesUpdated()
            theActivity,
            BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(productDetailsParamsList)
                .build()
        )
        MTLogK.d(this, "launchBillingFlow() > billing flow launch result: ${billingResult.toStringPlus(short = true)})")
        if (billingResult.responseCode != BillingResponseCode.OK) {
            MTLogK.w(this, "Error while launching billing flow! ${billingResult.responseCode}: ${billingResult.debugMessage}")
        }
        return billingResult.responseCode == BillingResponseCode.OK
    }

    override val hasBillingConfig: LiveData<Boolean?> by lazy {
        lclPrefRepository.pref.liveDataN(
            PREF_KEY_HAS_BILLING_CONFIG, PREF_KEY_HAS_BILLING_CONFIG_DEFAULT
        ).distinctUntilChanged()
    }

    private fun queryUserBillingConfig() {
        MTLogK.d(this, "queryUserBillingConfig()")
        if (!billingClient.isReady) {
            MTLogK.d(this, "queryUserBillingConfig() > SKIP (billing client NOT ready)")
            return // DO NOTHING (enableAutoServiceReconnection() will retry automatically)
        }
        if (billingClientResponseCode == BillingResponseCode.BILLING_UNAVAILABLE) {
            MTLogK.d(this, "queryUserBillingConfig() > SKIP (billing NOT available)")
            return
        }
        billingClient.getBillingConfigAsync(
            GetBillingConfigParams.newBuilder().build()
        ) { billingResult: BillingResult, billingConfig: BillingConfig? ->
            MTLogK.d(this, "onBillingConfigResponse(${billingResult.toStringPlus(short = true)}, ${billingConfig?.toStringPlus(short = true)})")
            if (billingResult.responseCode == BillingResponseCode.OK && billingConfig != null) {
                MTLogK.d(this, "onBillingConfigResponse() > country code: ${billingConfig.countryCode}.")
                lclPrefRepository.pref.edit {
                    putBoolean(PREF_KEY_HAS_BILLING_CONFIG, true)
                }
            } else {
                MTLogK.w(this, "Error while querying user billing config! ${billingResult.responseCode}: ${billingResult.debugMessage}")
            }
        }
    }
}
