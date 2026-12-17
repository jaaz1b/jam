group = "app.jam"

patches {
    about {
        name = "Jam patches for Apple Music"
        description = "Discord, Last.fm, themes and quicker animations for Apple Music on Android, for use with Morphe"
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

// The theme's rules run in the patch and again inside Apple Music: one copy of them, in the extension.
val sharedRules = tasks.register<Sync>("sharedRules") {
    from("../extensions/extension/src/main/java") { include("app/jam/music/look/**") }
    into(layout.buildDirectory.dir("shared-rules"))
}
sourceSets.main { java.srcDir(sharedRules) }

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
