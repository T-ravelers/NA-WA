package me.nawa.journey.dto.response;

import io.swagger.annotations.ApiModelProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JourneyItemExistsResponse {

    @ApiModelProperty(
        value = "같은 Journey에 같은 항목·방문 날짜 조합이 이미 있는지 여부",
        example = "false"
    )
    private boolean exists;

    @ApiModelProperty(
        value = "그 자리에 약속 카드가 있는지 여부. 담아만 둔 카드는 세지 않으므로 "
            + "exists가 true여도 이 값은 false일 수 있다. 약속 생성의 거절 조건이 아니다",
        example = "false"
    )
    private boolean appointmentLinked;
}
