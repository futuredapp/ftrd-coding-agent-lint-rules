import Foundation

// The forms the team config allows: a to-do comment with its Jira ticket and a suppression with its reason.
// scripts/verify.sh proves that the clean sample passes with them.

// TODO(KMP-123): read the URL from the remote config
struct Homepage {
    // reason: the URL is a constant, so it always parses
    // swiftlint:disable:next force_unwrapping
    let url = URL(string: "https://www.futured.app")!
}
