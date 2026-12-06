package fixture

// The real @Preview is not on this fixture's classpath; ignoreAnnotated matches the annotation by name.
annotation class Preview

// UnusedPrivateFunction ignores @Preview: a preview is only called by the IDE tooling.
@Preview
private fun greetingPreview(name: String): String = "hello $name"
