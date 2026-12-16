plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.jetbrains.kotlin.android) apply false
    alias(libs.plugins.jetbrains.kotlin.compose) apply false
}

import org.gradle.api.tasks.Copy

// Apply the pinned llama.cpp compatibility overlay before compiling its Kotlin/JNI sources.
// The submodule itself remains pinned; patched files are maintained under patches/llama.cpp.
val applyLlamaCppOverlay by tasks.registering(Copy::class) {
    from("patches/llama.cpp/ai_chat.cpp") {
        into("examples/llama.android/lib/src/main/cpp")
    }
    from("patches/llama.cpp/chat.cpp") {
        into("common")
    }
    from("patches/llama.cpp/InferenceEngineImpl.kt") {
        into("examples/llama.android/lib/src/main/java/com/arm/aichat/internal")
    }
    into(layout.projectDirectory.dir("third_party/llama.cpp"))
}

project(":llama") {
    tasks.configureEach {
        if (name == "preBuild" ||
            name.startsWith("configureCMake") ||
            name.startsWith("buildCMake") ||
            name.startsWith("externalNativeBuild")) {
            dependsOn(rootProject.tasks.named("applyLlamaCppOverlay"))
        }
    }
}
