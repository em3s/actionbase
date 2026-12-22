package com.kakao.actionbase.server

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class TenantApi(
    settings: Settings,
) {
    private val tenant = mapOf("tenant" to settings.tenant)

    @GetMapping("/v4")
    fun get(): Map<String, String> = tenant
}
