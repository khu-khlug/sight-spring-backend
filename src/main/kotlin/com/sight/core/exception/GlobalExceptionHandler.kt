package com.sight.core.exception

import com.sight.core.response.ErrorResponse
import jakarta.validation.ConstraintViolationException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.validation.method.ParameterErrors
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.method.annotation.HandlerMethodValidationException
import java.time.Instant

@ControllerAdvice
class GlobalExceptionHandler {
    @ExceptionHandler(BaseException::class)
    fun handleDiscordIntegrationNotFound(e: BaseException): ResponseEntity<ErrorResponse> {
        val errorResponse =
            ErrorResponse(
                statusCode = e.statusCode.value(),
                message = e.message,
                data = e.data,
                timestamp = Instant.now().toEpochMilli(),
            )
        return ResponseEntity.status(e.statusCode).body(errorResponse)
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidationException(e: MethodArgumentNotValidException): ResponseEntity<ErrorResponse> {
        val errors =
            e.bindingResult.fieldErrors.map { fieldError ->
                "${fieldError.field}: ${fieldError.defaultMessage}"
            }

        val errorResponse =
            ErrorResponse(
                statusCode = HttpStatus.BAD_REQUEST.value(),
                message = "입력값이 올바르지 않습니다",
                data = mapOf("errors" to errors),
                timestamp = Instant.now().toEpochMilli(),
            )
        return ResponseEntity.badRequest().body(errorResponse)
    }

    // 컨트롤러 파라미터에 직접 선언한 제약(@Positive 등)이 있으면 Spring MVC가 메서드 단위로 검증한다.
    // 이때는 @Valid 요청 본문의 오류도 이 예외로 오므로, 파라미터 오류와 본문 필드 오류를 MethodArgumentNotValidException과 같은 형식으로 응답한다.
    @ExceptionHandler(HandlerMethodValidationException::class)
    fun handleHandlerMethodValidationException(e: HandlerMethodValidationException): ResponseEntity<ErrorResponse> {
        val errors =
            e.allValidationResults.flatMap { result ->
                if (result is ParameterErrors) {
                    result.fieldErrors.map { fieldError -> "${fieldError.field}: ${fieldError.defaultMessage}" }
                } else {
                    result.resolvableErrors.map { error -> "${result.methodParameter.parameterName}: ${error.defaultMessage}" }
                }
            }

        val errorResponse =
            ErrorResponse(
                statusCode = HttpStatus.BAD_REQUEST.value(),
                message = "입력값이 올바르지 않습니다",
                data = mapOf("errors" to errors),
                timestamp = Instant.now().toEpochMilli(),
            )
        return ResponseEntity.badRequest().body(errorResponse)
    }

    @ExceptionHandler(ConstraintViolationException::class)
    fun handleConstraintViolationException(e: ConstraintViolationException): ResponseEntity<ErrorResponse> {
        val errors = e.constraintViolations.map { violation -> violation.message }
        val errorResponse =
            ErrorResponse(
                statusCode = HttpStatus.BAD_REQUEST.value(),
                message = "입력값이 올바르지 않습니다",
                data = mapOf("errors" to errors),
                timestamp = Instant.now().toEpochMilli(),
            )
        return ResponseEntity.badRequest().body(errorResponse)
    }
}
