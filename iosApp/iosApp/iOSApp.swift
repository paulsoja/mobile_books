import SwiftUI
import ComposeApp
import StoreKit

@main
struct iOSApp: App {
    init() {
        #if DEBUG
        let sandboxApiHost = ProcessInfo.processInfo.environment["BOOKS_SANDBOX_API_HOST"]
        #else
        let sandboxApiHost: String? = nil
        #endif
        IosBookBillingKt.startIosApp(store: BookStoreKit(), sandboxApiHost: sandboxApiHost)
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}

private final class BookStoreKit: NSObject, IosStoreKit {
    private var submit: ((String, @escaping (KotlinBoolean) -> KotlinUnit) -> KotlinUnit)?
    private var updates: Task<Void, Never>?

    func loadPrice(productId: String, language: String, complete: @escaping (String?) -> KotlinUnit) {
        Task { @MainActor in
            let product = try? await bookProduct(productId)
            let price = product.map { item in
                item.price.formatted(
                    item.priceFormatStyle.locale(Locale(identifier: language)).presentation(.narrow)
                )
            }
            _ = complete(price)
        }
    }

    func buy(productId: String, accountToken: String, complete: @escaping (IosCheckoutResult) -> KotlinUnit) {
        Task { @MainActor in
            do {
                guard let token = UUID(uuidString: accountToken) else {
                    _ = complete(.failed)
                    return
                }
                let product = try await bookProduct(productId)
                switch try await product.purchase(options: [.appAccountToken(token)]) {
                case .success(let verification):
                    let granted = await grant(verification, expectedAccount: token)
                    _ = complete(granted ? .purchased : .failed)
                case .pending:
                    _ = complete(.pending)
                case .userCancelled:
                    _ = complete(.cancelled)
                @unknown default:
                    _ = complete(.failed)
                }
            } catch {
                _ = complete(.failed)
            }
        }
    }

    func recover(accountToken: String, complete: @escaping () -> KotlinUnit) {
        Task { @MainActor in
            defer { _ = complete() }
            guard let token = UUID(uuidString: accountToken) else { return }
            for await result in StoreKit.Transaction.currentEntitlements {
                _ = await grant(result, expectedAccount: token)
            }
        }
    }

    func sync(complete: @escaping (KotlinBoolean) -> KotlinUnit) {
        Task { @MainActor in
            do {
                try await AppStore.sync()
                _ = complete(KotlinBoolean(bool: true))
            } catch {
                _ = complete(KotlinBoolean(bool: false))
            }
        }
    }

    func listen(
        submit: @escaping (String, @escaping (KotlinBoolean) -> KotlinUnit) -> KotlinUnit,
        onGranted: @escaping () -> KotlinUnit
    ) {
        Task { @MainActor in
            self.submit = submit
            updates?.cancel()
            updates = Task { @MainActor [weak self] in
                for await result in StoreKit.Transaction.updates {
                    if await self?.grant(result) == true {
                        _ = onGranted()
                    }
                }
            }
        }
    }

    @MainActor
    private func grant(_ result: VerificationResult<StoreKit.Transaction>, expectedAccount: UUID? = nil) async -> Bool {
        guard case .verified(let transaction) = result,
              transaction.productType == .nonConsumable,
              transaction.revocationDate == nil,
              let account = transaction.appAccountToken,
              expectedAccount == nil || expectedAccount == account,
              let submit else { return false }

        let granted = await withCheckedContinuation { continuation in
            _ = submit(result.jwsRepresentation) { response in
                continuation.resume(returning: response.boolValue)
                return KotlinUnit.shared
            }
        }
        if granted {
            await transaction.finish()
        }
        return granted
    }

    private func bookProduct(_ id: String) async throws -> Product {
        guard let product = try await Product.products(for: [id]).first,
              product.type == .nonConsumable else { throw StoreError.unavailable }
        return product
    }

    private enum StoreError: Error {
        case unavailable
    }
}
