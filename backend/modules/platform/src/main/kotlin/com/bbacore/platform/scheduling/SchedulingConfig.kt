package com.bbacore.platform.scheduling

import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling

/**
 * Turns on `@Scheduled` methods for the jobs of the modules (housekeeping today). A job that must run on one instance at a
 * time takes a PostgreSQL advisory lock itself; the scheduler only says when.
 */
@Configuration
@EnableScheduling
internal class SchedulingConfig
