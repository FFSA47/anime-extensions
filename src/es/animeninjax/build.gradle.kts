import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

yuzono {
    name = "Animeninjax"
    theme = "dooplay"
    versionCode = 1
    contentWarning = ContentWarning.SAFE
    libVersion = "16"

    source {
        lang = "es"
        baseUrl = "https://www.veranime.ninja"
    }
}

dependencies {
    implementation(project(":lib:voeextractor"))
    implementation(project(":lib:filemoonextractor"))
    implementation(project(":lib:doodextractor"))
    implementation(project(":lib:mp4upload"))
    implementation(project(":lib:megaextractor"))
    implementation(project(":lib:mixdropextractor"))
    implementation(project(":lib:universalextractor"))
}
