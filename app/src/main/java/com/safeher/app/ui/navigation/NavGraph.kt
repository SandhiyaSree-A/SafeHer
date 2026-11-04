package com.safeher.app.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.safeher.app.data.model.User
import com.safeher.app.ui.admin.AdminHomeScreen
import com.safeher.app.ui.admin.AdminViewModel
import com.safeher.app.ui.auth.AuthScreen
import com.safeher.app.ui.auth.AuthViewModel
import com.safeher.app.ui.offline.OfflineBanner
import com.safeher.app.ui.user.UserHomeScreen
import com.safeher.app.ui.sheild.SheildHomeScreen
import com.safeher.app.ui.sheild.SheildViewModel

@Composable
fun SafeHerNavGraph(
    navController: NavHostController,
    authViewModel: AuthViewModel,
    onSignOut: () -> Unit
) {
    var currentUserState by remember { mutableStateOf<User?>(null) }
    val sheildViewModel: SheildViewModel = viewModel()

    Column(modifier = Modifier.fillMaxSize()) {
        OfflineBanner()
        NavHost(
            navController = navController,
            startDestination = Screen.Auth.route,
            modifier = Modifier.weight(1f)
        ) {
            composable(Screen.Auth.route) {
                AuthScreen(
                    viewModel = authViewModel,
                    onAuthSuccess = { user ->
                        currentUserState = user
                        if (user.role == User.ROLE_ADMIN) {
                            navController.navigate(Screen.AdminHome.route) {
                                popUpTo(Screen.Auth.route) { inclusive = true }
                            }
                        } else {
                            navController.navigate(Screen.UserHome.route) {
                                popUpTo(Screen.Auth.route) { inclusive = true }
                            }
                        }
                    }
                )
            }

            composable(Screen.UserHome.route) {
                currentUserState?.let { user ->
                    UserHomeScreen(
                        user = user,
                        onNavigateToSheild = {
                            navController.navigate(Screen.SheildLearning.route)
                        },
                        onUserUpdated = { updatedUser ->
                            currentUserState = updatedUser
                        },
                        onSignOut = {
                            onSignOut()
                            currentUserState = null
                            navController.navigate(Screen.Auth.route) {
                                popUpTo(Screen.UserHome.route) { inclusive = true }
                            }
                        }
                    )
                }
            }

            composable(Screen.SheildLearning.route) {
                currentUserState?.let { user ->
                    SheildHomeScreen(
                        user = user,
                        viewModel = sheildViewModel,
                        onBack = {
                            navController.popBackStack()
                        }
                    )
                }
            }

            composable(Screen.AdminHome.route) {
                val user = currentUserState
                if (user == null || user.role != User.ROLE_ADMIN) {
                    // Security guard: Non-admin users are immediately redirected to UserHome
                    LaunchedEffect(user) {
                        if (user != null) {
                            navController.navigate(Screen.UserHome.route) {
                                popUpTo(Screen.AdminHome.route) { inclusive = true }
                            }
                        } else {
                            navController.navigate(Screen.Auth.route) {
                                popUpTo(Screen.AdminHome.route) { inclusive = true }
                            }
                        }
                    }
                } else {
                    val adminViewModel: AdminViewModel = viewModel()
                    AdminHomeScreen(
                        user = user,
                        adminViewModel = adminViewModel,
                        onSignOut = {
                            // Cancel all admin Firestore snapshot listeners on sign out
                            adminViewModel.cleanup()
                            onSignOut()
                            currentUserState = null
                            navController.navigate(Screen.Auth.route) {
                                popUpTo(Screen.AdminHome.route) { inclusive = true }
                            }
                        }
                    )
                }
            }

            composable(Screen.TrafficChatbot.route) {
                com.safeher.app.ui.chatbot.TrafficChatbotScreen(
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }
}
