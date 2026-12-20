val formatting by configurations.creating {
    attributes.attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.SHADOWED))
}
val analysis by configurations.creating

dependencies {
    formatting(libs.ktlint)
    analysis(libs.detekt)
}

for (name in listOf("ktlintCheck", "ktlintFormat")) {
    tasks.register<JavaExec>(name) {
        group = "verification"
        classpath = formatting
        mainClass.set("com.pinterest.ktlint.Main")
        if (name == "ktlintFormat") args("--format")
        args("app/src/**/*.kt", "*.gradle.kts", "app/*.gradle.kts")
    }
}

tasks.register<JavaExec>("detekt") {
    group = "verification"
    classpath = analysis
    mainClass.set("io.gitlab.arturbosch.detekt.cli.Main")
    args("--input", "app/src", "--config", "detekt.yml", "--report", "html:build/reports/detekt.html")
}
