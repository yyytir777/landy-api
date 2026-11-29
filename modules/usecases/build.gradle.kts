plugins {
    java
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.spotless)
}

dependencies {
    // 공개 계약의 입력 검증과 JSON 표현에 필요한 타입만 사용한다.
    implementation(libs.jakarta.validation.api)
    implementation(libs.jackson.annotations)
    implementation(libs.jackson3.databind)
    testImplementation(libs.spring.boot.starter.test)
}
