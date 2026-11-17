package com.bbacore.app

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.persistence.autoconfigure.EntityScan
import org.springframework.boot.runApplication
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

/** The one deployable. It only starts Spring and scans every module; no feature code lives in `app`. */
@SpringBootApplication(scanBasePackages = ["com.bbacore"])
@EntityScan("com.bbacore")
@EnableJpaRepositories("com.bbacore")
class BbaApplication

fun main(args: Array<String>) {
    runApplication<BbaApplication>(*args)
}
