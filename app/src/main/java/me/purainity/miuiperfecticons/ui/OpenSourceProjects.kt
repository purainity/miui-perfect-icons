package me.purainity.miuiperfecticons.ui

/** 开源项目条目：名称、作者、协议与主页 */
data class OpenSourceProject(
    val name: String,
    val author: String,
    val license: String,
    val url: String,
)

object OpenSourceProjects {
    val all = listOf(
        OpenSourceProject("Perfect-Icons-APP", "Perfect Icons Project Team", "GPL-3.0", "https://github.com/pzcn/MIUI-Icons-APP"),
        OpenSourceProject("Magisk Module Installer", "topjohnwu", "GPL-3.0", "https://github.com/topjohnwu/Magisk/blob/master/scripts/module_installer.sh"),
        OpenSourceProject("Material Symbols", "Google", "Apache License 2.0", "https://github.com/google/material-design-icons"),
        OpenSourceProject("Remix Icon", "Remix Design", "Apache License 2.0", "https://github.com/Remix-Design/RemixIcon/tree/v4.6.0"),
        OpenSourceProject("AndroidX", "Android Open Source Project", "Apache License 2.0", "https://github.com/androidx/androidx"),
        OpenSourceProject("View Binding", "Android Open Source Project", "Apache License 2.0", "https://android.googlesource.com/platform/frameworks/data-binding/"),
        OpenSourceProject("Material Components", "Google", "Apache License 2.0", "https://github.com/material-components/material-components-android"),
        OpenSourceProject("Kotlin", "JetBrains", "Apache License 2.0", "https://github.com/JetBrains/kotlin"),
        OpenSourceProject("kotlinx.coroutines", "JetBrains", "Apache License 2.0", "https://github.com/Kotlin/kotlinx.coroutines"),
        OpenSourceProject("kotlinx.serialization", "JetBrains", "Apache License 2.0", "https://github.com/Kotlin/kotlinx.serialization"),
        OpenSourceProject("JetBrains Annotations", "JetBrains", "Apache License 2.0", "https://github.com/JetBrains/java-annotations"),
        OpenSourceProject("Guava", "Google", "Apache License 2.0", "https://github.com/google/guava"),
        OpenSourceProject("Error Prone", "Google", "Apache License 2.0", "https://github.com/google/error-prone"),
        OpenSourceProject("JSpecify", "JSpecify Authors", "Apache License 2.0", "https://github.com/jspecify/jspecify"),
    )
}
