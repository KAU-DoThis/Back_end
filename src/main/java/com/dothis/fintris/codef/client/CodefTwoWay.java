package com.dothis.fintris.codef.client;

import com.dothis.fintris.codef.client.CodefApiClient.CodefResponse;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

// CODEF 추가 인증(문자 인증번호)을 이어 보낼 때 필요한 정보
// 처음 요청 본문(암호화된 비밀번호 포함)을 그대로 다시 보내야 해서 같이 들고 있는다. DB에 저장하지 않는다
public record CodefTwoWay(String path, Map<String, Object> body, Map<String, Object> twoWayInfo) {

    private static final String TWO_WAY_REQUIRED = "CF-03002";

    // 추가 인증을 요구한 응답이면 이어 보낼 정보를, 아니면 null을 준다
    static CodefTwoWay from(String path, Map<String, Object> body, CodefResponse response) {
        JsonNode data = response.data();
        if (response.result() == null || !TWO_WAY_REQUIRED.equals(response.result().code())
                || data == null || !data.path("continue2Way").asBoolean(false)) {
            return null;
        }
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("jobIndex", data.path("jobIndex").asInt());
        info.put("threadIndex", data.path("threadIndex").asInt());
        info.put("jti", data.path("jti").asString());
        info.put("twoWayTimestamp", data.path("twoWayTimestamp").asLong());
        return new CodefTwoWay(path, Map.copyOf(body), info);
    }

    // 처음 요청 본문에 is2Way·twoWayInfo·문자 인증번호를 붙인다
    Map<String, Object> continueBody(String smsAuthNo) {
        Map<String, Object> continued = new LinkedHashMap<>(body);
        continued.put("is2Way", true);
        continued.put("twoWayInfo", twoWayInfo);
        continued.put("smsAuthNo", smsAuthNo);
        return continued;
    }

    // 로그에 인증정보가 남지 않도록 막는다
    @Override
    public String toString() {
        return "CodefTwoWay[path=" + path + "]";
    }
}
