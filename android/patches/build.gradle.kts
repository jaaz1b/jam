group = "app.jam"

patches {
    about {
        name = "Jam patches for Apple Music"
        description = "Themes and quicker animations for Apple Music on Android, for use with Morphe"
        source = "https://github.com/jaaz1b/jam"
        author = "Jam"
        contact = "na"
        website = "https://github.com/jaaz1b/jam/tree/jam-apple-music/android"
        license = "GPLv3"
    }
}

// Only for the list of patches, never in the bundle.
val patchListGeneratorClasspath = configurations.create("patchListGeneratorClasspath")

dependencies {
    compileOnly(libs.gson)
    patchListGeneratorClasspath(libs.gson)
}

tasks {
    register<JavaExec>("generatePatchesList") {
        description = "Build patch with patch list"
        dependsOn(build)
        classpath = sourceSets["main"].runtimeClasspath + patchListGeneratorClasspath
        mainClass.set("util.PatchListGeneratorKt")
    }
}

tasks.named<JavaCompile>("compileJava") {
    sourceCompatibility = "11"
    targetCompatibility = "11"
}
