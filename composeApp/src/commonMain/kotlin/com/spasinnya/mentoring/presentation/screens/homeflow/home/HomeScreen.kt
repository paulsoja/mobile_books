package com.spasinnya.mentoring.presentation.screens.homeflow.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.spasinnya.mentoring.generated.resources.Res
import com.spasinnya.mentoring.generated.resources.ic_settings
import com.spasinnya.mentoring.generated.resources.billing_success
import com.spasinnya.mentoring.generated.resources.billing_pending
import com.spasinnya.mentoring.generated.resources.billing_failed
import org.jetbrains.compose.resources.stringResource
import com.spasinnya.mentoring.presentation.base.OnScreenResumed
import com.spasinnya.mentoring.presentation.base.UiState
import com.spasinnya.mentoring.presentation.base.rememberScreenModel
import com.spasinnya.mentoring.presentation.designsystem.composable.CoreTopBar
import com.spasinnya.mentoring.presentation.designsystem.composable.dialog.AppAlertDialog
import com.spasinnya.mentoring.presentation.designsystem.composable.dialog.toAlertTexts
import com.spasinnya.mentoring.presentation.designsystem.composable.dialog.toMessageTexts
import com.spasinnya.mentoring.presentation.designsystem.composable.loading.LoadingOverlay
import com.spasinnya.mentoring.presentation.designsystem.composable.states.ErrorState
import com.spasinnya.mentoring.presentation.screens.homeflow.settings.SettingsModalBottomSheet
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    navigateToProfile: () -> Unit,
    navigateToPromoCodes: () -> Unit,
    navigateToAuthors: () -> Unit,
    navigateToSpasinnyaBooks: () -> Unit,
    navigateToSpasinnyaChurch: () -> Unit,
    navigateToWeeks: (bookId: String, bookNumber: Int) -> Unit,
    navigateToLogin: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val (viewModel, state) = setupHomeScreenModel(
        navigateToLogin = navigateToLogin,
        navigateToProfile = navigateToProfile,
        showSnackbar = { message -> scope.launch { snackbarHostState.showSnackbar(message) } }
    )

    OnScreenResumed { viewModel.dispatchEvent(HomeContract.Event.ScreenResumed) }

    Scaffold(
        modifier = Modifier.fillMaxSize().background(Color(0xFFF5F7FC)).systemBarsPadding(),
        containerColor = Color(0xFFF5F7FC),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        },
        topBar = {
            CoreTopBar(
                actionIcon = Res.drawable.ic_settings,
                onActionClicked = { viewModel.dispatchEvent(HomeContract.Event.ToggleSettingsDialog(true)) }
            )
        },
        content = { padding ->
            val books = state.books
            if (state.hasError) {
                ErrorState(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    texts = state.error.toAlertTexts(),
                    onClick = { viewModel.dispatchEvent(HomeContract.Event.OnErrorClick) }
                )
            } else if (books is UiState.Present && state.showLoader.not()) {
                HomeContent(
                    books = books.data,
                    isPurchaseLoading = state.isPurchaseLoading,
                    navigateToWeeks = navigateToWeeks,
                    padding = padding,
                    onEvent = viewModel::dispatchEvent,
                )
            }

            LoadingOverlay(visible = state.showLoader)

            if (state.showSettingsDialog) {
                SettingsModalBottomSheet(
                    onClose = { viewModel.dispatchEvent(HomeContract.Event.ToggleSettingsDialog(false)) },
                    onLanguageChosen = { viewModel.dispatchEvent(HomeContract.Event.OnLanguageChosen(it)) },
                    onProfileClick = {
                        viewModel.dispatchEvent(HomeContract.Event.ToggleSettingsDialog(false))
                        viewModel.dispatchEvent(HomeContract.Event.OnProfileClick)
                    },
                    onPromoCodesClick = navigateToPromoCodes,
                    onRestorePurchases = if (state.canRestorePurchases) {
                        { viewModel.dispatchEvent(HomeContract.Event.RestorePurchases) }
                    } else null,
                    onLogoutClick = { viewModel.dispatchEvent(HomeContract.Event.ToggleLogoutDialog(true)) },
                    onAuthorsClick = navigateToAuthors,
                    onSpasinnyaBooksClick = navigateToSpasinnyaBooks,
                    onSpasinnyaChurchClick = navigateToSpasinnyaChurch,
                )
            }

            AppAlertDialog(
                state = state.logoutDialog,
                mapTexts = { it.toMessageTexts() },
                onDismiss = { viewModel.dispatchEvent(HomeContract.Event.ToggleLogoutDialog(false)) },
                onConfirm = {
                    viewModel.dispatchEvent(HomeContract.Event.Logout)
                    viewModel.dispatchEvent(HomeContract.Event.ToggleLogoutDialog(false))
                },
            )
        }
    )
}

@Composable
fun setupHomeScreenModel(
    navigateToLogin: () -> Unit,
    navigateToProfile: () -> Unit,
    showSnackbar: (String) -> Unit,
): Pair<HomeViewModel, HomeContract.State> {
    val purchaseSuccess = stringResource(Res.string.billing_success)
    val purchasePending = stringResource(Res.string.billing_pending)
    val purchaseFailed = stringResource(Res.string.billing_failed)
    return rememberScreenModel<HomeViewModel, HomeContract.State, HomeContract.Effect>(
        onEffect = { effect ->
            when (effect) {
                HomeContract.Effect.NavigateToLogin -> navigateToLogin.invoke()
                is HomeContract.Effect.PurchaseMessage -> showSnackbar(when (effect.kind) {
                    PurchaseMessageKind.Success -> purchaseSuccess
                    PurchaseMessageKind.Pending -> purchasePending
                    PurchaseMessageKind.Failed -> purchaseFailed
                })
                HomeContract.Effect.NavigateToProfile -> navigateToProfile.invoke()
            }
        }
    )
}
