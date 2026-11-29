plugins {
    java
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.spotless)
}

dependencies {
    implementation(project(":usecases"))

    implementation(libs.spring.boot.starter.validation)
    implementation(libs.springdoc.scalar)
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.tx)
    implementation(libs.slf4j.api)
    // 사용자 API가 대체한 Spring Data 페이지 해석과 공통 페이지 입력의 호환을 테스트에서만 비교한다.
    testImplementation(libs.spring.data.commons)
    testImplementation(libs.spring.boot.starter.webmvc.test)
}
