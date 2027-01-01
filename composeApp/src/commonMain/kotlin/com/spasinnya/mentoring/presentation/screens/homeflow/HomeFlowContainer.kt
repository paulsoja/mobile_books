package com.spasinnya.mentoring.presentation.screens.homeflow

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.spasinnya.mentoring.domain.enums.OtpPurpose
import com.spasinnya.mentoring.presentation.designsystem.composable.CoreTopAppBar
import com.spasinnya.mentoring.presentation.navigation.Screen
import com.spasinnya.mentoring.presentation.screens.authflow.newpassword.NewPasswordScreen
import com.spasinnya.mentoring.presentation.screens.authflow.otp.OtpScreen
import com.spasinnya.mentoring.presentation.screens.homeflow.home.HomeScreen
import com.spasinnya.mentoring.presentation.screens.homeflow.lessons.LessonsScreen
import com.spasinnya.mentoring.presentation.screens.homeflow.profile.ProfileScreen
import com.spasinnya.mentoring.presentation.screens.homeflow.weeks.WeeksScreen

@Composable
fun HomeFlowContainer(onLogout: () -> Unit) {

    val navController = rememberNavController()
    val uriHandler = LocalUriHandler.current

    NavHost(
        modifier = Modifier.fillMaxSize(),
        navController = navController,
        startDestination = Screen.HomeFlow.HomeScreen,
        enterTransition = {
            slideIntoContainer(
                AnimatedContentTransitionScope.SlideDirection.Left,
                animationSpec = tween(500)
            )
        },
        exitTransition = {
            slideOutOfContainer(
                AnimatedContentTransitionScope.SlideDirection.Left,
                animationSpec = tween(500)
            )
        },
        popEnterTransition = {
            slideIntoContainer(
                AnimatedContentTransitionScope.SlideDirection.Right,
                animationSpec = tween(500)
            )
        },
        popExitTransition = {
            slideOutOfContainer(
                AnimatedContentTransitionScope.SlideDirection.Right,
                animationSpec = tween(500)
            )
        }
    ) {
        composable<Screen.HomeFlow.HomeScreen> {
            HomeScreen(
                navigateToWeeks = { bookId, bookNumber ->
                    navController.navigate(Screen.HomeFlow.WeeksScreen(bookId, bookNumber))
                },
                navigateToProfile = { navController.navigate(Screen.HomeFlow.ProfileScreen) },
                navigateToSpasinnyaBooks = { uriHandler.openUri("https://spasinnya-books.tilda.ws/") },
                navigateToSpasinnyaChurch = { uriHandler.openUri("https://spasinnya.com/") },
                navigateToLogin = onLogout
            )
        }
        composable<Screen.HomeFlow.ProfileScreen> {
            ProfileScreen(
                navigateToLogin = onLogout,
                navigateBack = { navController.navigateUp() },
                navigateToChangePassword = { email ->
                    navController.navigate(Screen.AuthFlow.OtpScreen(email, OtpPurpose.PASSWORD_RESET.name))
                }
            )
        }
        composable<Screen.AuthFlow.OtpScreen> {
            PasswordChangeLayout(onBack = { navController.navigateUp() }) {
                OtpScreen(
                    navigateToHome = { navController.popBackStack(Screen.HomeFlow.ProfileScreen, false) },
                    navigateToNewPassword = { email, code ->
                        navController.navigate(Screen.AuthFlow.NewPasswordScreen(email, code))
                    }
                )
            }
        }
        composable<Screen.AuthFlow.NewPasswordScreen> {
            PasswordChangeLayout(onBack = { navController.navigateUp() }) {
                NewPasswordScreen(
                    onPasswordChanged = {
                        navController.popBackStack(Screen.HomeFlow.ProfileScreen, inclusive = false)
                    }
                )
            }
        }
        composable<Screen.HomeFlow.WeeksScreen> {
            val params = it.toRoute<Screen.HomeFlow.WeeksScreen>()
            WeeksScreen(
                bookNumber = params.bookNumber,
                bookId = params.bookId,
                navigateBack = { navController.navigateUp() },
                navigateToLessons = { bookId, weekNumber ->
                    navController.navigate(Screen.HomeFlow.LessonsScreen(bookId, weekNumber))
                }
            )

        }
        composable<Screen.HomeFlow.LessonsScreen> {
            val params = it.toRoute<Screen.HomeFlow.LessonsScreen>()
            LessonsScreen(
                bookId = params.bookId,
                weekNumber = params.weekNumber,
                navigateBack = { navController.navigateUp() },
            )
        }
    }
}

@Composable
private fun PasswordChangeLayout(onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFFF5F7FC)).systemBarsPadding().imePadding()
    ) {
        CoreTopAppBar(onBackClick = onBack)
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            content()
        }
    }
}
