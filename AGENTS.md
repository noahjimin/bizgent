# AGENTS.md
이 저장소에서 작업하는 코딩 에이전트는 작업 전에 반드시 아래 두 파일을 읽고 따른다.
- CLAUDE.md: 팀 작업 규칙, 코드 구조, 명령어, Thymeleaf 주의점
- 01_기획/사계절_PROJECT.md (v0.09): 기능·규칙의 기준 문서. 화면설계서·유스케이스·ERD는 갱신 전까지 참고용이며, 다르면 코드를 맞추지 말고 차이만 보고한다.

## 반드시 지킬 것
- 수정 전에 계획을 먼저 보여 주고, 사용자가 승인한 뒤에 수정한다.
- git status로 미커밋 변경을 확인하고 다른 작업 내용을 보존한다.
- application-local.yml(API 키·DB 비밀번호)은 열거나 출력하거나 수정하지 않는다. 키 값은 코드·로그·출력 어디에도 쓰지 않는다.
- README, 01~04 기획·설계 문서, .gitignore는 요청이 있을 때만 수정한다.
- UI 텍스트는 모두 한글로 쓴다.
- AI 연동은 기존 구조(OpenAiService, OpenAiClient, OpenAiProperties, AiContextBuilder, PromptLoader, prompts/*.txt, callOrMock)를 재사용하고 같은 패턴으로 작성한다. 회원 이름·이메일·연락처·상세 주소는 AI에 보내지 않는다.
- 작업이 끝나면 수정한 파일, 바뀐 내용, 브라우저 확인 방법을 보고한다. 서버 재시작이 필요하면 알려 준다.
