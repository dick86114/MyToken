import Foundation

extension UsageAPIError {
    var displayError: UsageDisplayError {
        switch self {
        case .invalidKey:
            return .invalidKey
        case .transport:
            return .network
        case .invalidResponse:
            return .invalidResponse
        case .server(statusCode: 401):
            return .invalidKey
        case let .server(statusCode):
            return .server(statusCode: statusCode)
        }
    }

    var storeError: UsageStoreError {
        switch self {
        case .invalidKey:
            return .invalidKey
        case .transport:
            return .network
        case .invalidResponse:
            return .invalidResponse
        case .server(statusCode: 401):
            return .invalidKey
        case let .server(statusCode):
            return .server(statusCode: statusCode)
        }
    }

    var isAuthenticationFailure: Bool {
        switch self {
        case .invalidKey, .server(statusCode: 401), .server(statusCode: 403):
            return true
        case .transport, .invalidResponse, .server:
            return false
        }
    }
}
