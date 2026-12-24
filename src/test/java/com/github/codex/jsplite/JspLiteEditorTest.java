package com.github.codex.jsplite;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.List;

public class JspLiteEditorTest extends BasePlatformTestCase {
    // ---- 이동 ----

    public void testGotoIncludeDirectiveFromWebRoot() {
        myFixture.addFileToProject("webapp/WEB-INF/inc/header.jsp", "x");
        assertGotoFile("webapp/a/t.jsp", "<%@ include file=\"/WEB-INF/inc/hea<caret>der.jsp\" %>", "header.jsp");
    }

    public void testGotoJspIncludeAndForward() {
        myFixture.addFileToProject("webapp/a/b.jsp", "x");
        assertGotoFile("webapp/a/t.jsp", "<jsp:include page=\"b<caret>.jsp?x=1\" flush=\"true\"/>", "b.jsp");
        assertGotoFile("webapp/a/t2.jsp", "<jsp:forward page='/a/b.j<caret>sp'/>", "b.jsp");
    }

    public void testCallWithCallbackIsNotDeclaration() {
        assertGotoText("<script>\ncallAjax(1, function(r) {\n});\nfunction /*here*/callAjax(n, cb) { }\ncall<caret>Ajax(2);\n</script>");
    }

    public void testGotoObjectLiteralMethod() {
        assertGotoText("<script>\nvar other = { submit : function() {} };\nvar form = {\n  // don't break\n  a : { submit : function() {} },\n"
                + "  /*here*/submit : function() {}\n};\nform.sub<caret>mit();\n</script>");
        assertGotoText("<script>\nvar form = { x: 1, /*here*/submit() { } };\nform.sub<caret>mit();\n</script>");
        assertGotoText("<script>\napp.form = { /*here*/submit: () => 1 };\napp.form.sub<caret>mit();\n</script>");
        assertGotoText("<script>\nform.submit = function() {};\nform.sub<caret>mit();\n</script>", "submit = function");
    }

    public void testGotoFromEventAttribute() {
        assertGotoText("<a onclick=\"sa<caret>ve('${x}')\">a</a>\n<script>\nfunction /*here*/save(a) {}\n</script>");
    }

    public void testGotoJstlVariable() {
        assertGotoText("<c:forEach items=\"${list}\" var=\"item\">${it<caret>em.name}</c:forEach>", "item\">");
    }

    public void testGotoExternalObjectLiteralMethod() {
        myFixture.addFileToProject("webapp/js/form.js", "var form = {\n  submit : function() {}\n};");
        PsiElement target = gotoTarget("webapp/t.jsp", "<script src=\"/js/form.js\"></script>\n<script>\nform.sub<caret>mit();\n</script>");
        assertNotNull(target);
        assertEquals("form.js", target.getContainingFile().getName());
    }

    public void testPlainTextAndJavaDoNotSearchProjectScripts() {
        myFixture.addFileToProject("js/a.js", "function hello() {}\nvar hello2 = 1;");
        assertNull(gotoTarget("t1.jsp", "<p>hel<caret>lo</p>"));
        assertNull(gotoTarget("t2.jsp", "<% hel<caret>lo(); %>"));
        assertNotNull(gotoTarget("t3.jsp", "<script>\nhel<caret>lo();\n</script>"));
    }

    // ---- 하이라이팅 ----

    /** 편집하면서 부분 갱신된 색이, 파일을 새로 열었을 때의 색과 같아야 한다. */
    public void testIncrementalHighlightingMatchesFullHighlighting() {
        String text = "<%@ page import=\"a.B\" %>\n<td class=\"a\">성명(필수)</td>\nvar a = foo(1);\n<input value=\"<c:out value=\"${x.y}\"/>\">\n"
                + "본문 ${a} 안내\n<script>\nif (a<b) { c('<%=d(\"e\")%>'); } // f\n</script>\n<style>.a{color:red;margin:0}</style>\n<% } // g %>\n";
        String[] inserts = {"\"", "<", ">", "%>", "<%", "}", "${", ";", "(", "\n", "'", "a", "//", "/*"};
        myFixture.configureByText("t.jsp", text);
        var editor = (com.intellij.openapi.editor.ex.EditorEx) myFixture.getEditor();
        var document = editor.getDocument();
        java.util.Random random = new java.util.Random(7);
        for (int step = 0; step < 600; step++) {
            int offset = random.nextInt(document.getTextLength() + 1);
            boolean delete = random.nextInt(3) == 0 || document.getTextLength() > 900;
            com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                if (delete) document.deleteString(offset, Math.min(document.getTextLength(), offset + 1 + random.nextInt(4)));
                else document.insertString(offset, inserts[random.nextInt(inserts.length)]);
            });
            assertEquals("step " + step, highlights(new com.intellij.openapi.editor.ex.util.LexerEditorHighlighter(
                    new com.github.codex.jsplite.highlighting.JspLiteSyntaxHighlighter(), editor.getColorsScheme()), document.getText()),
                    highlights(editor.getHighlighter(), null));
        }
    }

    private static String highlights(com.intellij.openapi.editor.highlighter.EditorHighlighter highlighter, String text) {
        if (text != null) highlighter.setText(text);
        StringBuilder result = new StringBuilder();
        for (var it = highlighter.createIterator(0); !it.atEnd(); it.advance()) {
            result.append(it.getStart()).append(' ').append(it.getTokenType()).append('\n');
        }
        return result.toString();
    }

    // ---- 주석 ----

    public void testLineCommentInScriptlet() {
        assertAction(IdeActions.ACTION_COMMENT_LINE, "<%\n<caret>int a = 1;\n%>", "<%\n//int a = 1;\n%>");
        assertAction(IdeActions.ACTION_COMMENT_LINE, "<%\n<caret>//int a = 1;\n%>", "<%\nint a = 1;\n%>");
    }

    public void testLineCommentInStyle() {
        assertAction(IdeActions.ACTION_COMMENT_LINE, "<style>\n<caret>.a { }\n</style>", "<style>\n/*.a { }*/\n</style>");
        assertAction(IdeActions.ACTION_COMMENT_LINE, "<style>\n<caret>/*.a { }*/\n</style>", "<style>\n.a { }\n</style>");
    }

    public void testLineCommentInHtmlAndScript() {
        assertAction(IdeActions.ACTION_COMMENT_LINE, "<p>\n<caret><b>a</b>\n</p>", "<p>\n<!--<b>a</b>-->\n</p>");
        assertAction(IdeActions.ACTION_COMMENT_LINE, "<script>\n<caret>a();\n</script>", "<script>\n//a();\n</script>");
    }

    public void testBlockCommentInScriptlet() {
        assertAction(IdeActions.ACTION_COMMENT_BLOCK, "<% <selection>int a;</selection> %>", "<% /*int a;*/ %>");
    }

    // ---- 자동완성 ----

    public void testCompleteTagAfterPrefix() {
        assertCompletion("<c:forE<caret>", "c:forEach", "<c:forEach items=\"<caret>\">");
    }

    public void testCompleteTagWithoutAttribute() {
        assertCompletion("<c:cho<caret>", "c:choose", "<c:choose><caret>");
    }

    public void testCompleteClosingTag() {
        assertCompletion("<c:if test=\"\"></c:i<caret>", "c:if", "<c:if test=\"\"></c:if><caret>");
    }

    public void testCompleteDirectiveDoesNotDuplicate() {
        assertCompletion("<%@ inc<caret>", "<%@ include file=\"\" %>", "<%@ include file=\"\" %><caret>");
        assertCompletion("<%@<caret>", "<%@ include file=\"\" %>", "<%@ include file=\"\" %><caret>");
    }

    public void testCompleteEl() {
        assertCompletion("${reqS<caret>}", "requestScope", "${requestScope<caret>}");
    }

    private void assertCompletion(String before, String item, String after) {
        myFixture.configureByText("t.jsp", before);
        myFixture.completeBasic();
        List<String> items = myFixture.getLookupElementStrings();
        if (items != null) {
            assertTrue(item + " not in " + items, items.contains(item));
            for (var element : myFixture.getLookupElements()) {
                if (!element.getLookupString().equals(item)) continue;
                myFixture.getLookup().setCurrentItem(element);
                break;
            }
            myFixture.type('\n');
        }
        myFixture.checkResult(after);
    }

    private void assertAction(String action, String before, String after) {
        myFixture.configureByText("t.jsp", before);
        myFixture.performEditorAction(action);
        assertEquals(after, myFixture.getEditor().getDocument().getText());
    }

    private void assertGotoFile(String path, String text, String expectedName) {
        PsiElement target = gotoTarget(path, text);
        assertTrue("target: " + target, target instanceof PsiFile);
        assertEquals(expectedName, ((PsiFile) target).getName());
    }

    /** 이동한 위치 바로 앞에 here 표시가 있어야 한다. */
    private void assertGotoText(String text) {
        int offset = targetOffset(text);
        assertTrue("moved to " + offset, myFixture.getFile().getText().substring(0, offset).endsWith("/*here*/"));
    }

    private void assertGotoText(String text, String expectedPrefix) {
        int offset = targetOffset(text);
        assertTrue("moved to " + offset, myFixture.getFile().getText().substring(offset).startsWith(expectedPrefix));
    }

    private int targetOffset(String text) {
        PsiElement target = gotoTarget("goto.jsp", text);
        assertNotNull("no target", target);
        ((com.intellij.pom.Navigatable) target).navigate(true);
        return myFixture.getEditor().getCaretModel().getOffset();
    }

    private PsiElement gotoTarget(String path, String text) {
        VirtualFile existing = myFixture.findFileInTempDir(path);
        if (existing != null) {
            myFixture.saveText(existing, text);
        } else {
            existing = myFixture.addFileToProject(path, text).getVirtualFile();
        }
        myFixture.configureFromExistingVirtualFile(existing);
        return GotoDeclarationAction.findTargetElement(getProject(), myFixture.getEditor(), myFixture.getCaretOffset());
    }
}
