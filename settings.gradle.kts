rootProject.name = "landy"
include("landy-apis", "landy-admin", "landy-batch", "core", "contract-ocr", "web", "usecases")

listOf("core", "contract-ocr", "web", "usecases").forEach { name ->
    project(":$name").projectDir = file("modules/$name")
}

// 루트의 카탈로그를 읽어 버전을 한곳에서 관리한다.
dependencyResolutionManagement {
    versionCatalogs {
        create("libs") { from(files("libs.versions.toml")) }
    }
}
