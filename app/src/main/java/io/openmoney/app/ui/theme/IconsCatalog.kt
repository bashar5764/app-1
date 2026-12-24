package io.openmoney.app.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AttachMoney
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Commute
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FamilyRestroom
import androidx.compose.material.icons.rounded.Fastfood
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.LocalGroceryStore
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Redeem
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.graphics.vector.ImageVector

object IconsCatalog {
    val allIcons: Map<String, ImageVector> = linkedMapOf(
        "wallet" to Icons.Rounded.AccountBalanceWallet,
        "payments" to Icons.Rounded.Payments,
        "credit_card" to Icons.Rounded.CreditCard,
        "account_balance" to Icons.Rounded.AccountBalance,
        "savings" to Icons.Rounded.Savings,
        "attach_money" to Icons.Rounded.AttachMoney,
        "restaurant" to Icons.Rounded.Restaurant,
        "grocery" to Icons.Rounded.LocalGroceryStore,
        "coffee" to Icons.Rounded.Coffee,
        "fastfood" to Icons.Rounded.Fastfood,
        "directions_car" to Icons.Rounded.DirectionsCar,
        "gas" to Icons.Rounded.LocalGasStation,
        "commute" to Icons.Rounded.Commute,
        "home" to Icons.Rounded.Home,
        "wifi" to Icons.Rounded.Wifi,
        "phone" to Icons.Rounded.PhoneAndroid,
        "shopping_bag" to Icons.Rounded.ShoppingBag,
        "clothes" to Icons.Rounded.Checkroom,
        "devices" to Icons.Rounded.Devices,
        "medical_services" to Icons.Rounded.MedicalServices,
        "movie" to Icons.Rounded.Movie,
        "games" to Icons.Rounded.SportsEsports,
        "music" to Icons.Rounded.MusicNote,
        "subscriptions" to Icons.Rounded.Subscriptions,
        "school" to Icons.Rounded.School,
        "card_giftcard" to Icons.Rounded.CardGiftcard,
        "charity" to Icons.Rounded.VolunteerActivism,
        "fitness_center" to Icons.Rounded.FitnessCenter,
        "flight" to Icons.Rounded.Flight,
        "family_restroom" to Icons.Rounded.FamilyRestroom,
        "pets" to Icons.Rounded.Pets,
        "build" to Icons.Rounded.Build,
        "work" to Icons.Rounded.Work,
        "trending_up" to Icons.AutoMirrored.Rounded.TrendingUp,
        "redeem" to Icons.Rounded.Redeem,
        "category" to Icons.Rounded.Category,
        "more_horiz" to Icons.Rounded.MoreHoriz
    )

    val paletteColors: List<Long> = listOf(
        0xFF0E6B58L,
        0xFF2E7D32L,
        0xFF00897BL,
        0xFF1565C0L,
        0xFF0288D1L,
        0xFF3949ABL,
        0xFF6A1B9AL,
        0xFFAD1457L,
        0xFFD32F2FL,
        0xFFE65100L,
        0xFFF9A825L,
        0xFF6D4C41L,
        0xFF546E7AL,
        0xFFE57373L,
        0xFF64B5F6L,
        0xFF81C784L,
        0xFFBA68C8L,
        0xFFFF8A65L
    )

    fun resolve(key: String): ImageVector = allIcons[key] ?: Icons.Rounded.Category
}
