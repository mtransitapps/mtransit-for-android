@file:Suppress("unused")

package org.mtransit.android.billing

import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingConfig
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import kotlinx.datetime.DatePeriod
import org.mtransit.android.commons.toDateTimeLog

@Suppress("SpellCheckingInspection")
private const val LOG_TAG = "BillingKtx"

private const val P4W3D = "P4W3D"

val ProductDetails.PricingPhase.billingDatePeriod: DatePeriod?
    get() = DatePeriod.parseOrNull(this.billingPeriod)

fun Purchase.toStringPlus(short: Boolean = false) = buildString {
    append(if (short) "P{" else "Purchase{")
    productsList.takeIf { it.isNotEmpty() }?.let {
        append("products:[${it.size}]:${it.joinToString { product -> product.toStringPlus(short = short) }}, ")
    }
    orderId?.let { append("orderId:$it, ") }
    if (short) {
        append("purchase{time:${purchaseTime.toDateTimeLog()}|state:$purchaseState|token:*** (${purchaseToken.length})}, ")
    } else {
        append("purchaseTime:${purchaseTime.toDateTimeLog()},")
        append("purchaseState:$purchaseState, ")
        append("purchaseToken: *** (${purchaseToken.length}), ")
    }
    if (isAcknowledged) append("acknowledged, ")
    if (isSuspended) append("suspended, ")
    append("}")
}

fun Purchase.Product.toStringPlus(short: Boolean = false) = buildString {
    append(if (short) "PP{" else "Product{")
    append(if (short) "ID:" else "productId:").append(productId).append(", ")
    quantity.takeIf { it > 0 }?.let { append(if (short) "qty:$it, " else "quantity:$it, ") }
    if (isAutoRenewing() == true) append("autoRenewing, ")
    append("}")
}

fun BillingResult.toStringPlus(short: Boolean = false) = buildString {
    if (responseCode == BillingResponseCode.OK) {
        append(if (short) "BR{" else "BillingResult{")
        append("OK")
        append("}")
    } else {
        append(this@toStringPlus.toString()) // incl. response code string + debug message
    }
}

fun BillingConfig.toStringPlus(short: Boolean = false) = buildString {
    append(if (short) "BC{" else "BillingConfig{")
    append(if (short) "cc:$countryCode," else "countryCode: $countryCode, ")
    append("}")
}

fun ProductDetails.toStringPlus(short: Boolean = false) = buildString {
    append(if (short) "PD{" else "ProductDetails{")
    append("title: $title, ")
    append(if (short) "desc:" else "description:").append(description).append(", ")
    append("name: $name, ")
    append(if (short) "ID:" else "productId:").append(productId).append(", ")
    subscriptionOfferDetails?.takeIf { it.isNotEmpty() }?.let { append("$productType: ${it.toStringPlus(short = short)}") }
    oneTimePurchaseOfferDetailsList?.takeIf { it.isNotEmpty() }?.let { append("$productType: ${it.size}") } // TODO more details (unused currently)
    append("}")
}

fun List<ProductDetails.SubscriptionOfferDetails>.toStringPlus(short: Boolean = false) = buildString {
    append(if (short) "SODs{" else "SubscriptionOfferDetails{")
    append("[$size]:")
    append(joinToString { subscriptionOfferDetails -> subscriptionOfferDetails.toStringPlus(short = short) })
    append("}")
}

fun ProductDetails.SubscriptionOfferDetails.toStringPlus(short: Boolean = false) = buildString {
    append(if (short) "SOD{" else "SubscriptionOfferDetails{")
    append(if (short) "base:" else "basePlanId:").append(basePlanId).append(", ")
    installmentPlanDetails?.let { append("installmentPlanId: ${it.toStringPlus(short = short)}, ") }
    append(if (short) "ID:" else "offerId:").append(offerId).append(", ")
    offerTags.takeIf { it.isNotEmpty() }?.let { append(if (short) "tags:" else "offerTags:").append(offerTags).append(", ") }
    append(if (short) "token:" else "offerToken:").append(offerToken).append(", ")
    append(if (short) "PHs:" else "pricingPhases:").append(pricingPhases.toStringPlus(short = short)).append(", ")
    append("}")
}

fun ProductDetails.PricingPhases.toStringPlus(short: Boolean = false) = buildString {
    append(if (short) "PHs{" else "PricingPhases{")
    append("[${pricingPhaseList.size}]:")
    append(pricingPhaseList.joinToString { it.toStringPlus(short = short) })
    append("}")
}

fun ProductDetails.PricingPhase.toStringPlus(short: Boolean = false) = buildString {
    append(if (short) "PH{" else "PricingPhase{")
    if (short) {
        append("billing: $billingPeriod")
        billingCycleCount.takeIf { it > 0 }?.let { append("[$it]") }
        append(", ")
    } else {
        append("billingPeriod: $billingPeriod, ")
        billingCycleCount.takeIf { it > 0 }?.let { append("billingCycleCount: $it, ") }
    }
    append(
        buildString {
            append(if (short) "recurrence: " else "recurrenceMode: ")
            when (recurrenceMode) {
                ProductDetails.RecurrenceMode.INFINITE_RECURRING -> append("infinite")
                ProductDetails.RecurrenceMode.FINITE_RECURRING -> append("finite")
                ProductDetails.RecurrenceMode.NON_RECURRING -> append("non-recurring")
                else -> append("unknown")
            }
            append(", ")
        }
    )
    if (short) {
        append("price: $formattedPrice ($priceAmountMicros, $priceCurrencyCode), ")
    } else {
        append("formattedPrice: $formattedPrice, ")
        append("priceAmountMicros: $priceAmountMicros, ")
        append("priceCurrencyCode: $priceCurrencyCode, ")
    }
    append("}")
}

fun ProductDetails.InstallmentPlanDetails.toStringPlus(short: Boolean = false) = buildString {
    append(if (short) "IPD{" else "InstallmentPlanDetails{")
    if (short) {
        append("installment: $installmentPlanCommitmentPaymentsCount, ")
        append("subsequent: $subsequentInstallmentPlanCommitmentPaymentsCount")
    } else {
        append("installmentPlanCommitmentPayments: $installmentPlanCommitmentPaymentsCount, ")
        append("subsequentCommitmentPayments: $subsequentInstallmentPlanCommitmentPaymentsCount")
    }
    append("}")
}
