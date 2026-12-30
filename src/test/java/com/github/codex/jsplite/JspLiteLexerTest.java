package com.github.codex.jsplite;

import com.github.codex.jsplite.lexer.JspLiteLexer;
import com.intellij.psi.tree.IElementType;
import junit.framework.TestCase;

import java.util.ArrayList;
import java.util.List;

public class JspLiteLexerTest extends TestCase {
    public void testLineCommentStopsAtScriptletEnd() {
        String text = "<% } // end if %>\n<div id=\"a\">hi</div>";
        assertToken(text, "// end if ", "CODE_COMMENT");
        assertToken(text, "%>", "JSP_SCRIPTLET");
        assertToken(text, "div", "HTML_TAG");
        assertToken(text, "id", "HTML_ATTRIBUTE");
    }

    public void testLessThanInScriptIsOperator() {
        String text = "<script>\nfor (var i=0;i<arr.length;i++) { foo(i); }\nvar z = 1;\n</script>";
        assertToken(text, "arr", "VARIABLE");
        assertToken(text, "length", "PROPERTY");
        assertToken(text, "foo", "FUNCTION");
        assertEquals(2, tokens(text).stream().filter("KEYWORD[var]"::equals).count());
    }

    public void testJstlTagInScriptIsStillTag() {
        String text = "<script>\nvar a = 1;\n<c:if test=\"${x}\">\nvar b = a<c;\n</c:if>\nvar d = 2;\n</script>\n<p>";
        assertToken(text, "c:if", "HTML_TAG");
        assertToken(text, "test", "HTML_ATTRIBUTE");
        assertToken(text, "c", "VARIABLE");
        assertToken(text, "d", "VARIABLE");
        assertToken(text, "p", "HTML_TAG");
    }

    public void testHtmlTemplateInScriptIsStillTag() {
        String text = "<script type=\"text/template\">\n<div class=\"a\">\n</div>\n</script>";
        assertToken(text, "div", "HTML_TAG");
        assertToken(text, "class", "HTML_ATTRIBUTE");
    }

    public void testElInsideAttribute() {
        String text = "<input value=\"a${user.name}b\" class=\"c\">";
        assertToken(text, "\"a", "HTML_STRING");
        assertToken(text, "${", "EL_EXPRESSION");
        assertToken(text, "name", "PROPERTY");
        assertToken(text, "b\"", "HTML_STRING");
        assertToken(text, "class", "HTML_ATTRIBUTE");
    }

    public void testNestedQuotesInAttribute() {
        String text = "<input value=\"<%=map.get(\"x\")%>\" class=\"b\">";
        assertToken(text, "\"x\"", "STRING");
        assertToken(text, "get", "FUNCTION");
        assertToken(text, "class", "HTML_ATTRIBUTE");
        assertToken(text, "\"b\"", "HTML_STRING");
    }

    public void testCustomTagDirectlyInsideTag() {
        String text = "<option value=\"1\" <c:if test=\"${a}\">selected</c:if> class=\"b\">text</option>";
        assertToken(text, "selected", "HTML_ATTRIBUTE");
        assertToken(text, "class", "HTML_ATTRIBUTE");
        assertToken(text, "text", "TEXT");
    }

    public void testNestedTagInAttribute() {
        String text = "<input value=\"<c:out value=\"${x}\"/>\" class=\"b\">text";
        assertToken(text, "c:out", "HTML_TAG");
        assertToken(text, "x", "VARIABLE");
        assertToken(text, "class", "HTML_ATTRIBUTE");
        assertToken(text, "text", "TEXT");
    }

    public void testJspInsideScriptString() {
        String text = "<script>\nvar a = \"<%=request.getParameter(\"x\")%>\";\nvar b = 1;\n</script>";
        assertToken(text, "getParameter", "FUNCTION");
        assertToken(text, "\"x\"", "STRING");
        assertToken(text, "b", "VARIABLE");
    }

    public void testUnclosedScriptStringEndsAtLine() {
        String text = "<script>\nvar a = \"<%=x%>\nvar b = 1;\n</script>";
        assertToken(text, "b", "VARIABLE");
    }

    public void testScriptTagWithJspAttributeKeepsScriptState() {
        String text = "<script <%=x%>>\nvar a = 1;\nsave\n</script>";
        assertToken(text, "save", "VARIABLE");
    }

    public void testPlainTextIsNotCode() {
        assertToken("<td class=\"a\">성명</td>", "성명", "TEXT");
        assertToken("<td>성명(필수)</td>", "성명(필수)", "TEXT");
        assertToken("성명(필수)\n", "성명(필수)", "TEXT");
        assertToken("* 필수 입력\n", "* 필수 입력", "TEXT");
        assertToken("작성자: 홍길동\n", "작성자: 홍길동", "TEXT");
        assertToken("Name: John\n", "Name: John", "TEXT");
        assertToken("&nbsp;\n", "&nbsp;", "TEXT");
        assertToken("안녕 ${name}\n", "안녕 ", "TEXT");
    }

    public void testBareCodeFragmentIsStillCode() {
        String text = "function save(a) {\n  var b = foo(a);\n  if (b) {\n    form.submit();\n  }\n}\n$('#x').hide();\nx = 1;\n";
        assertToken(text, "function", "KEYWORD");
        assertToken(text, "save", "FUNCTION");
        assertToken(text, "if", "KEYWORD");
        assertToken(text, "submit", "FUNCTION");
        assertToken(text, "hide", "FUNCTION");
        assertToken(text, "x", "VARIABLE");
        assertToken("/* a\n b */\nvar x;", "/* a\n b */", "CODE_COMMENT");
    }

    public void testCss() {
        String text = "<style>\n@media screen { .a:hover { color: red; margin: 0 } }\n.b{border:solid;width:50%}\n</style>";
        assertToken(text, ".a", "CSS_SELECTOR");
        assertToken(text, "hover", "CSS_SELECTOR");
        assertToken(text, "color", "CSS_PROPERTY");
        assertToken(text, "red", "CSS_VALUE");
        assertToken(text, "margin", "CSS_PROPERTY");
        assertToken(text, ".b", "CSS_SELECTOR");
        assertToken(text, "border", "CSS_PROPERTY");
        assertToken(text, "solid", "CSS_VALUE");
        assertToken(text, "width", "CSS_PROPERTY");
        assertToken(text, "50%", "NUMBER");
    }

    public void testNumbers() {
        assertToken("<script>a = 10-x;</script>", "10", "NUMBER");
        assertToken("<script>a = 1e-5;</script>", "1e-5", "NUMBER");
    }

    public void testEscapedBackslashEndsString() {
        String text = "<% String a = \"C:\\\\\"; int b = 1; %>";
        assertToken(text, "b", "VARIABLE");
    }

    public void testElWithMapLiteral() {
        String text = "<p>${ {'a':1}.a }</p>";
        assertToken(text, "}", "RBRACE");
        assertEquals("EL_EXPRESSION[}]", tokens(text).get(tokens(text).size() - 5));
    }

    /** IntelliJ는 편집 시 초기 상태(0) 토큰부터 다시 렉싱하므로 결과가 전체 렉싱과 같아야 한다. */
    public void testRestartFromInitialStateIsConsistent() {
        String text = "<%@ page language=\"java\" %>\n<table>\n<tr><td class=\"a\">성명(필수) 안내</td></tr>\nvar x = foo(1);\n"
                + "본문, 예시 ${a.b} 입니다 (참고)\n<% int a = 1; // c %> foo(b);\n<script>\nif (a<b) { c(\"${d}\"); }\n</script>\n"
                + "<style>.a{color:red}</style>\n  form.submit();\n</table>\n";
        List<String> full = tokensFrom(text, 0);
        JspLiteLexer lexer = new JspLiteLexer();
        lexer.start(text, 0, text.length(), 0);
        while (lexer.getTokenType() != null) {
            int next = lexer.getTokenEnd();
            boolean initial = lexer.getState() == 0;
            lexer.advance();
            if (!initial || next >= text.length()) continue;
            List<String> restarted = tokensFrom(text, next);
            assertEquals("restart at " + next, full.subList(full.size() - restarted.size(), full.size()), restarted);
        }
    }

    public void testLongLineIsNotQuadratic() {
        String text = "<p>\n" + "foo(a) ".repeat(30_000);
        long start = System.nanoTime();
        tokens(text);
        assertTrue((System.nanoTime() - start) / 1_000_000 < 3_000);
    }

    /** 어떤 위치에서 잘린 문서라도 빈틈 없이 끝까지 렉싱해야 한다. */
    public void testRegexLiteralIsNotCommentOrString() {
        String text = "<script>\na.replace(/^\\/*/, '');\nb = /[/*\"]/g;\nc = d / 2 / e;\nsave();\n</script>";
        assertToken(text, "/^\\/*/", "STRING");
        assertToken(text, "/[/*\"]/g", "STRING");
        assertToken(text, "e", "VARIABLE");
        assertToken(text, "save", "FUNCTION");
    }

    public void testEveryPrefixIsCovered() {
        String text = "<%@ include file=\"a\" %><a b=\"<c:out value='${x}'/><%=y(\"z\")%>\"><script>'${a}<%=b%>'+`x`;a<b/*c*/</script>"
                + "<style>a{b:${c};}</style><!-- d --><%-- e --%>${ {'f':1} }<% g(\"%>";
        for (int end = 0; end <= text.length(); end++) {
            JspLiteLexer lexer = new JspLiteLexer();
            lexer.start(text, 0, end, 0);
            int position = 0;
            while (lexer.getTokenType() != null) {
                assertEquals(position, lexer.getTokenStart());
                assertTrue("empty token at " + position + " of " + end, lexer.getTokenEnd() > position);
                position = lexer.getTokenEnd();
                lexer.advance();
            }
            assertEquals(end, position);
        }
    }

    private static void assertToken(String text, String token, String type) {
        List<String> tokens = tokens(text);
        assertTrue(type + "[" + token + "] not in " + tokens, tokens.contains(type + "[" + token + "]"));
    }

    private static List<String> tokens(String text) {
        List<String> result = tokensFrom(text, 0);
        result.removeIf(token -> token.startsWith("WHITE_SPACE"));
        return result;
    }

    private static List<String> tokensFrom(String text, int start) {
        JspLiteLexer lexer = new JspLiteLexer();
        lexer.start(text, start, text.length(), 0);
        List<String> result = new ArrayList<>();
        while (lexer.getTokenType() != null) {
            IElementType type = lexer.getTokenType();
            result.add(type + "[" + text.substring(lexer.getTokenStart(), lexer.getTokenEnd()) + "]");
            lexer.advance();
        }
        return result;
    }
}
