package com.sight.controllers.http.dto

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.databind.DeserializationContext
import com.fasterxml.jackson.databind.JsonDeserializer
import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import com.sight.domain.group.GroupStatus
import jakarta.validation.constraints.NotNull

data class EndGroupRequest(
    // 종료 결과. 상태 이름 문자열만 받으며, SUCCESS·FAIL이 아닌 상태 이름은 서비스가 거부한다.
    @field:NotNull(message = "종료 상태는 필수입니다")
    @JsonDeserialize(using = GroupStatusNameDeserializer::class)
    val status: GroupStatus?,
)

// 상태 이름과 정확히 같은 문자열만 GroupStatus로 바꾼다.
// Jackson 기본 변환은 숫자와 숫자 문자열을 enum 순서로 바꿔 {"status":2}를 SUCCESS로 받으므로, 그 밖의 값은 요청 본문 오류(400)로 거부한다.
class GroupStatusNameDeserializer : JsonDeserializer<GroupStatus>() {
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): GroupStatus {
        if (!parser.hasToken(JsonToken.VALUE_STRING)) {
            return context.handleUnexpectedToken(GroupStatus::class.java, parser) as GroupStatus
        }
        val name = parser.text
        return GroupStatus.entries.find { it.name == name }
            ?: context.handleWeirdStringValue(GroupStatus::class.java, name, "상태 이름이 아닙니다") as GroupStatus
    }
}
