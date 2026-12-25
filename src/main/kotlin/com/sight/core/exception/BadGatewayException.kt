package com.sight.core.exception

import org.springframework.http.HttpStatus

class BadGatewayException(message: String, data: Any? = null) : BaseException(HttpStatus.BAD_GATEWAY, message, data)
