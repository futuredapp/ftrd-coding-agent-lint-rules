package app.futured.lint.detekt.library

// ScreenNamePairingLibraryTest reads the compiled form of these types, as an Android module reads the shared module.

interface GiftScreen

internal class GiftComponent : GiftScreen

interface PanelScreen

internal object HomePanel : PanelScreen

interface MenuScreen {
    object Home : MenuScreen
}

interface OfferScreen

internal object OfferScreenPreviews : OfferScreen
