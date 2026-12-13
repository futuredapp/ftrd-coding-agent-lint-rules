package app.futured.sample

// The forms the team config allows: a to-do comment with its Jira ticket and a suppression with its reason.
// scripts/verify.sh proves that the clean sample passes with them.

// TODO(KMP-123): read the timeout from the remote config
// reason: the timeout is a product decision, not a magic number
@Suppress("MagicNumber")
fun timeoutMillis(seconds: Int): Int = seconds * 1000
