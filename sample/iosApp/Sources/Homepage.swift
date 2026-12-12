import Foundation

// The forms the team config allows: a to-do comment with its Jira ticket and a suppression with its reason.
// scripts/verify.sh proves that the clean sample passes with them.

// TODO(KMP-123): read the hosts from the remote config
struct Homepage {
    let hosts = ["www.futured.app"]

    // reason: hosts is a constant with one item
    // swiftlint:disable:next force_unwrapping
    var host: String { hosts.first! }
}
