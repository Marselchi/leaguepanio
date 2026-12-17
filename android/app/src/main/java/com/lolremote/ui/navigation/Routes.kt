package com.lolremote.ui.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
data object PairingRoute : NavKey

@Serializable
data object LobbyRoute : NavKey

@Serializable
data object ChampSelectRoute : NavKey

@Serializable
data object RunesRoute : NavKey
