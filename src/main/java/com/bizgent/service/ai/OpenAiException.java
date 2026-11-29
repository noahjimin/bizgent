package com.bizgent.service.ai;

/** OpenAI 호출 실패 (오류 응답·타임아웃·응답 형식 이상). 메시지에는 키나 요청 본문을 넣지 않는다. */
public class OpenAiException extends RuntimeException {

    /** HTTP 상태 코드. 응답을 받지 못했으면(타임아웃 등) 0 */
    private final int status;

    public OpenAiException(int status, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}
