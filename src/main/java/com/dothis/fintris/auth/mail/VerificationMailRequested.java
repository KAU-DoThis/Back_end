package com.dothis.fintris.auth.mail;

// 가입하거나 인증 전 계정으로 로그인했을 때 인증번호 메일을 보내 달라는 이벤트
public record VerificationMailRequested(String email, String code) {
}
