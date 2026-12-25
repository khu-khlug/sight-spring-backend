package com.sight.core.exception

import org.springframework.http.HttpStatus

class TooManyRequestsException(message: String) : BaseException(HttpStatus.TOO_MANY_REQUESTS, message)
