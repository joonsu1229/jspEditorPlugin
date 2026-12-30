# JSP Lite for IntelliJ IDEA Community

JSP Lite는 IntelliJ IDEA Community Edition에서 JSP 파일을 조금 더 편하게 읽고 편집하기 위한 경량 플러그인입니다.

IntelliJ IDEA Community Edition은 Ultimate Edition처럼 JSP/Java EE 지원을 제공하지 않습니다. 이 플러그인은 완전한 JSP 런타임이나 Java EE 프로젝트 모델을 구현하지 않고, 커뮤니티 버전에서 특히 부족한 에디터 경험에 집중합니다.

## 지원 파일

- `.jsp`
- `.jspf`
- `.jspx`
- `.tag`
- `.tagx`

## 주요 기능

- JSP directive, scriptlet, declaration, expression, JSP comment 하이라이팅
- HTML tag, attribute, string, comment, doctype 하이라이팅
- EL expression 하이라이팅 및 기본 EL 키워드 인식
- `<script>` 안의 JavaScript 유사 코드 하이라이팅
- `<style>` 안의 CSS 유사 코드 하이라이팅
- JSP/HTML/JavaScript/CSS/스크립틀릿 문맥별 주석 처리
- JSP directive, JSTL tag, EL implicit object, 자주 쓰는 attribute 자동완성
- 선언된 JSTL prefix를 읽어서 `c`, `fmt` 외 커스텀 prefix 자동완성에 반영
- `<%@ include file="..." %>`, `<jsp:include page="..." />`, `<jsp:forward page="..." />` 경로 이동
- JSP 내부 JavaScript 함수/변수 이동
- `<script src="...">`로 연결된 JavaScript 파일의 함수 선언 이동
- `Settings > Editor > Color Scheme > JSP Lite` 색상 설정 페이지 제공

## 0.1.12 변경점

- `<script>`와 `onclick` 등에서 JS 함수 이름을 자동완성합니다. `iKEP.`처럼 객체 이름을 쓰면 그 객체의 함수만 보여줍니다.
- `<spring:message>`, `<fmt:message>` 등의 메시지 키에서 `.properties`로 이동하고, 없는 키를 경고합니다.
- `class="..."`의 이름에서 CSS 선언으로 이동합니다.
- `${user}`의 `user`에서 컨트롤러의 `addAttribute("user", ...)`로 이동합니다.
- include한 파일이 없거나 자기 자신이면 경고합니다.
- 이스케이프 없이 출력되는 EL을 경고하고 고쳐 줍니다. 기본으로 꺼져 있으며 `Settings > Editor > Inspections > JSP Lite`에서 켤 수 있습니다.
- 0.1.8부터 IntelliJ 2022.2에 없는 API를 써서 코드 접기에서 오류가 날 수 있던 문제를 고쳤습니다.

## 0.1.11 변경점

- 0.1.7부터 `iKEP.showDialog(...)`처럼 다른 JS 파일에 있는 함수로 이동하지 못하던 문제를 고쳤습니다. JS 정규식 안의 `/*`, `//`, 따옴표를 주석이나 문자열로 잘못 보던 것이 원인입니다.

## 0.1.10 변경점

- 함수 선언을 `Ctrl+클릭`(`Ctrl+B`)하면 호출한 곳을 보여줍니다. 현재 JSP, include 관계의 JSP, 거기 연결된 JS에서 찾습니다.
- 같은 `.js` 파일 안에서 이미 보이는 위치로 이동할 때 스크롤 위치를 유지합니다.

## 0.1.9 변경점

- 이동할 대상이 이미 화면에 보이면 스크롤하지 않고 커서만 옮깁니다.

## 0.1.8 변경점

- 괄호 짝과 태그 짝(`<c:if>`와 `</c:if>`)을 강조합니다.
- 여는 태그의 `>`를 입력하면 닫는 태그를 넣습니다.
- 함수, 스크립틀릿, 주석, `<script>`, `<style>`, 커스텀 태그 블록을 접을 수 있습니다.
- Structure 창과 `Ctrl+F12`에 파일 안의 함수 목록을 보여줍니다.
- 짝이 맞지 않는 JSP/JSTL 태그를 경고합니다. (`Settings > Editor > Inspections > JSP Lite`에서 끌 수 있음)
- include된 JSP와 그 JSP가 불러오는 JS에서도 함수를 찾습니다.
- 스크립틀릿과 `<%@ page import %>`의 클래스 이름에서 자바 파일로 이동합니다. (메서드, 타입 분석은 하지 않음)
- `<script src>`, `<link href>` 파일로 이동합니다.
- include, script, link 경로를 자동완성합니다.
- `.tld`, `.tag` 파일의 커스텀 태그와 속성, `fn:` 함수를 자동완성합니다. include된 JSP에 선언된 taglib도 인식합니다.
- JSP 코드가 있는 줄은 `<!-- -->` 대신 `<%-- --%>`로 주석 처리합니다.
- 주석 처리된 함수로 이동하지 않습니다.
- `<option <c:if test="...">selected</c:if>>` 하이라이팅을 바로잡았습니다.
- 큰 파일에서 편집 후 백그라운드 분석이 오래 걸리던 문제를 개선했습니다.

## 0.1.7 변경점

- `<%@ include %>`, `<jsp:include>`, `<jsp:forward>` 경로 이동이 동작하지 않던 문제를 고쳤습니다.
- `callAjax(1, function(r) {` 같은 호출문을 함수 선언으로 오인하던 문제를 고쳤습니다.
- `var form = { submit: function() {} }` 형태의 객체 메서드로 이동할 수 있습니다.
- 일반 텍스트, 태그, 스크립틀릿에서는 프로젝트 전체 JS를 검색하지 않으며, 검색 중 입력하면 바로 취소됩니다.
- `<% } // end if %>` 뒤쪽, JS의 `i<arr.length`, CSS 속성, 속성값 안의 EL/JSP 하이라이팅을 바로잡았습니다.
- `<td>성명(필수)</td>` 같은 일반 텍스트를 코드 색으로 칠하지 않습니다.
- 스크립틀릿과 `<style>` 안에서는 `//`, `/* */`로 주석 처리합니다.
- 태그 자동완성에서 prefix와 directive가 중복 입력되던 문제, 닫는 태그에 속성이 붙던 문제, 커서 위치를 고쳤습니다.
- 회귀 테스트를 추가했습니다.

## 0.1.6 변경점

- 다크 테마 기준 단일 RGB 색상을 제거했습니다.
- 토큰별 구분감은 유지하면서 라이트/다크 테마별 기본색을 `JBColor`로 분리했습니다.
- 각 색상 키는 IntelliJ 기본 `DefaultLanguageHighlighterColors` fallback에도 연결했습니다.
- JavaScript property 색상을 낮추고 dot 앞 변수 색상을 강조해 `item.apprDivision` 같은 코드의 가독성을 개선했습니다.
- 외부 JS 함수/변수 이동 탐색은 유지하되, 검색 시간이 5초를 넘으면 중단하도록 조정했습니다.

## 설치

빌드된 ZIP 파일을 IntelliJ IDEA Community Edition에 직접 설치합니다.

```text
build\distributions\jsp-lite-intellij-plugin-0.1.12.zip
```

설치 순서:

1. IntelliJ IDEA Community Edition을 엽니다.
2. `File > Settings > Plugins`로 이동합니다.
3. 톱니바퀴 아이콘을 누릅니다.
4. `Install Plugin from Disk...`를 선택합니다.
5. `build\distributions\jsp-lite-intellij-plugin-0.1.12.zip`을 선택합니다.
6. IntelliJ를 재시작합니다.

`.jsp` 파일이 여전히 plain text나 다른 파일 형식으로 열린다면 `Settings > Editor > File Types`에서 `*.jsp` 등록을 확인하세요. 잘못된 파일 형식에 등록되어 있으면 제거한 뒤 `JSP Lite`에 다시 추가하면 됩니다.

## 색상 설정

JSP Lite는 IntelliJ의 Color Scheme 시스템을 사용합니다.

설정 위치:

```text
Settings > Editor > Color Scheme > JSP Lite
```

색상이 마음에 들지 않으면 여기서 JSP directive, JSP expression, HTML tag, code variable, code parameter, code property, CSS value, code comment 등을 직접 조정할 수 있습니다.

## 빌드

저장소 루트에서 실행합니다.

```powershell
.\gradlew.bat buildPlugin
```

생성 위치:

```text
build\distributions\
```

현재 버전의 설치 파일:

```text
build\distributions\jsp-lite-intellij-plugin-0.1.12.zip
```

## 개발 환경

- Java toolchain: 21
- Java compile target: 11
- Gradle IntelliJ Platform Plugin 사용
- IntelliJ 경로: `gradle.properties`의 `platformLocalPath` (경로가 없으면 `platformVersion` 배포본을 내려받음)

`gradle.properties`에는 개발 PC의 JDK, trustStore 경로가 들어 있습니다. 다른 PC에서는 저장소 파일을 고치지 말고 `%USERPROFILE%\.gradle\gradle.properties`에 같은 키를 적으면 그 값이 우선합니다.

```properties
org.gradle.java.home=C:/경로/jdk21
org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8
platformLocalPath=C:/경로/IntelliJ IDEA Community Edition
```

테스트 실행:

```powershell
.\gradlew.bat test
```

## 현재 범위

JSP Lite가 목표로 하는 범위:

- JSP 파일을 Community Edition에서 JSP답게 열기
- JSP, HTML, EL, script, style이 섞인 파일의 가독성 개선
- 오래된 JSP 프로젝트에서 자주 필요한 include 이동과 기본 자동완성 제공
- 복잡한 IDE 통합보다 빠르고 가벼운 편집 경험 유지

구현하지 않는 범위:

- IntelliJ IDEA Ultimate 수준의 JSP PSI
- Servlet/Jakarta EE 프로젝트 모델 통합
- Java type resolution
- Java refactoring inside JSP scriptlet
- 태그 짝 외의 JSP inspection
- JSP 컴파일 또는 런타임 검증

## 구조

```text
src/main/java/com/github/codex/jsplite/
  JspLiteLanguage.java
  JspLiteFileType.java
  JspLiteParserDefinition.java
  lexer/
    JspLiteLexer.java
    JspLiteTokenTypes.java
  structure/
    JspLiteStructure.java
    JspLiteStructureViewFactory.java
  project/
    JspLiteProjectFiles.java
    JspLiteTagLibrary.java
  inspection/
    JspLiteUnclosedTagInspection.java
  highlighting/
    JspLiteSyntaxHighlighter.java
    JspLiteColorSettingsPage.java
    JspLiteSyntaxHighlighterFactory.java
  completion/
    JspLiteCompletionContributor.java
  editor/
    JspLiteCommenter.java
    JspLiteBraceMatcher.java
    JspLiteTypedHandler.java
    JspLiteTagHighlightFactory.java
    JspLiteFoldingBuilder.java
    JspLiteWordSelectionFilter.java
  navigation/
    JspLiteGotoDeclarationHandler.java
    JspLiteJavaClasses.java
    JspLiteNavigation.java
    JspLiteUsages.java
    JspLiteScriptScrollKeeper.java
```

## 주의사항

이 플러그인은 실용적인 lightweight lexer와 정규식 기반 탐색을 사용합니다. 큰 JSP 파일이나 복잡한 동적 include, 복잡한 JavaScript 번들 구조에서는 Ultimate Edition 수준의 정확도를 기대하면 안 됩니다.

대신 Community Edition에서 JSP를 plain text로 보는 상황을 피하고, 레거시 JSP 프로젝트를 빠르게 읽고 수정하는 데 초점을 맞춥니다.
