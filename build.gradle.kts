plugins {
    java
    id("org.springframework.boot") version "3.5.10"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "com.uit"
version = "0.0.1-SNAPSHOT"
description = "pet-rescue-api"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

configurations {
    compileOnly {
        extendsFrom(configurations.annotationProcessor.get())
    }
}

repositories {
    mavenCentral()
}

dependencies {
    // Spring Boot Starters
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-mail")

    // Event-Driven Architecture
    implementation("org.springframework.boot:spring-boot-starter-amqp")        // RabbitMQ
    implementation("org.springframework.boot:spring-boot-starter-data-redis")  // Redis
    implementation("org.springframework.boot:spring-boot-starter-websocket")   // WebSocket notifications

    // Flyway (managed by Spring dependency-management)
    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")

    // JWT (jjwt)
    implementation("io.jsonwebtoken:jjwt-api:0.12.6")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:0.12.6")
    runtimeOnly("io.jsonwebtoken:jjwt-jackson:0.12.6")

    // OpenAPI Documentation
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:2.8.5")

    // MapStruct for DTO mapping
    implementation("org.mapstruct:mapstruct:1.6.3")
    annotationProcessor("org.mapstruct:mapstruct-processor:1.6.3")
    annotationProcessor("org.projectlombok:lombok-mapstruct-binding:0.2.0")

    // Hibernate Spatial (PostGIS support)
    implementation("org.hibernate.orm:hibernate-spatial")

    // Cloudinary SDK for media uploads
    implementation("com.cloudinary:cloudinary-http45:1.39.0")

    // AOP (for audit logging)
    implementation("org.springframework.boot:spring-boot-starter-aop")

    // Database — PostgreSQL
    runtimeOnly("org.postgresql:postgresql")

    // Database — MongoDB (chat + social posts, see migrate.md)
    implementation("org.springframework.boot:spring-boot-starter-data-mongodb")

    // Claude API — DA2 Intelligent Post Processing (PostAnalysisPort)
    implementation("com.anthropic:anthropic-java:2.34.0")

    // Lombok
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    // Development
    developmentOnly("org.springframework.boot:spring-boot-devtools")

    // Testing
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.security:spring-security-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("com.h2database:h2")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:mongodb")
}

tasks.withType<Test> {
    // Tests do not go through main(), which pins UTC in production. Run them the way production runs.
    systemProperty("user.timezone", "UTC")
}

tasks.test {
    useJUnitPlatform { excludeTags("eval") }
}

// Offline evaluation of scam detection (docs/scam-detection-plan-2026-12-15.md §8): writes eval/scam/report.md.
// ./gradlew scamEval -PscamModels=claude-haiku-5-5,gemini-3.5-flash-lite   (API keys from the environment)
tasks.register<Test>("scamEval") {
    description = "Scores eval/scam/gold.jsonl with each configuration and writes eval/scam/report.md"
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform { includeTags("eval") }
    filter { includeTestsMatching("*ScamEvaluation") }
    workingDir = projectDir
    systemProperty("scamModels", (project.findProperty("scamModels") ?: "").toString())
    outputs.upToDateWhen { false }
    testLogging { showStandardStreams = true }
}

// Offline evaluation of the "for you" feed on simulated personas: writes eval/feed/report.md.
tasks.register<Test>("feedEval") {
    description = "Ranks simulated feeds with each strategy and writes eval/feed/report.md"
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform { includeTags("eval") }
    filter { includeTestsMatching("*FeedRankingEvaluation") }
    workingDir = projectDir
    outputs.upToDateWhen { false }
    testLogging { showStandardStreams = true }
}
