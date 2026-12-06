plugins {
    id("ru.vyarus.animalsniffer")
}

group = "mertalisahin"

patches {
    about {
        name = "mertalisahin's piko extras"
        description = "Custom Instagram patches, meant to be used alongside the official piko bundle"
        source = "git@github.com:mertalisahin/piko.git"
        author = "mertalisahin"
        contact = "na"
        website = "https://github.com/mertalisahin/piko"
        license = "GNU General Public License v3.0"
    }
}

dependencies {
    // Patch code runs inside Morphe Manager on Android, so check it against the Android 29 API.
    add("signature", "com.toasttab.android:gummy-bears-api-29:0.15.0@signature")

    implementation(libs.morphe.patches.library)

    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
}

tasks {
    matching { it.name == "check" || it.name == "buildAndroid" || it.name == "jar" }.configureEach {
        dependsOn("animalsnifferMain")
    }

    // The APKM-backed patch test loads all of Instagram's dex files.
    test {
        useJUnitPlatform()
        maxHeapSize = "6g"
    }
}
