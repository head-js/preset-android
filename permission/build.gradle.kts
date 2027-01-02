import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    `maven-publish`
}

val libraryVersion = "0.0.3"

android {
    namespace = "com.lisitede.preset.android.permission"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    publishing {
        singleVariant("release")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    implementation("com.github.getActivity:XXPermissions:18.63")
}

providers.gradleProperty("permissionTag").orNull?.let { tag ->
    val expectedTag = "permission-$libraryVersion"
    require(tag == expectedTag && tag.matches(Regex("""permission-\d+\.\d+\.\d+"""))) {
        "Expected tag $expectedTag (permission-X.Y.Z), got $tag"
    }

    val publicationGroup = "com.github.head-js.preset-android"
    val buildInfoArtifactId = "z-build-info"
    val buildInfoJar = tasks.register<Jar>("buildInfoJar") {
        archiveBaseName.set(buildInfoArtifactId)
        archiveVersion.set(tag)
        manifest {
            attributes(
                "Implementation-Title" to "permission",
                "Implementation-Version" to libraryVersion,
                "Git-Tag" to tag
            )
        }
    }

    publishing.publications.create<MavenPublication>("buildInfo") {
        groupId = publicationGroup
        artifactId = buildInfoArtifactId
        version = tag
        artifact(buildInfoJar)
    }

    afterEvaluate {
        publishing.publications.create<MavenPublication>("release") {
            groupId = publicationGroup
            artifactId = "permission"
            version = tag
            from(project.components["release"])
        }
    }
}
