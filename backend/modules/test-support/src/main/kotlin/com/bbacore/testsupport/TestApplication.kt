package com.bbacore.testsupport

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.persistence.autoconfigure.EntityScan
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

/**
 * The application a module's tests start: the same scanning as the real one (`app`, `BbaApplication`), over
 * whatever modules are on the test classpath. A module's tests therefore run its own code with the modules
 * below it, and nothing above.
 */
@SpringBootApplication(scanBasePackages = ["com.bbacore"])
@EntityScan("com.bbacore")
@EnableJpaRepositories("com.bbacore")
class TestApplication {
    /** Replaces the system clock, so tests can move time ([MutableClock]). */
    @Bean
    @Primary
    fun testClock(): MutableClock = MutableClock()
}
