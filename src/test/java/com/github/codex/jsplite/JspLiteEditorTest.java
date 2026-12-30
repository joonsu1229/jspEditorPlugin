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

    /** 토큰 묶음은 내부 최적화일 뿐이므로 분석 결과와 선택 동작에 드러나면 안 된다. */
    public void testChunksAreInvisible() {
        String text = "<c:if test=\"${a}\">\n<script>\nfunction save(a) { b(a, 1); }\n</script>\n</c:if>\n".repeat(200);
        myFixture.configureByText("t.jsp", text);
        assertTrue(myFixture.getFile().getNode().getChildren(null).length < 300);
        var fromPsi = com.github.codex.jsplite.structure.JspLiteStructure.of(myFixture.getFile());
        var fromText = com.github.codex.jsplite.structure.JspLiteStructure.of(text);
        assertEquals(200, fromPsi.functions().size());
        assertEquals(fromText.tags().size(), fromPsi.tags().size());
        for (int i = 0; i < fromText.tags().size(); i++) assertEquals(fromText.tags().get(i).nameRange(), fromPsi.tags().get(i).nameRange());

        myFixture.getEditor().getCaretModel().moveToOffset(text.indexOf("save", 2000) + 1);
        PsiElement parent = myFixture.getFile().findElementAt(myFixture.getCaretOffset()).getParent();
        for (int i = 0; i < 12; i++) {
            myFixture.performEditorAction(IdeActions.ACTION_EDITOR_SELECT_WORD_AT_CARET);
            assertFalse(parent.getText().equals(myFixture.getEditor().getSelectionModel().getSelectedText()));
        }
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
        assertCompletion("<c:forE<caret>", "c:forEach", "<c:forEach items=\"<caret>\"></c:forEach>");
    }

    public void testCompleteTagWithoutAttribute() {
        assertCompletion("<c:cho<caret>", "c:choose", "<c:choose><caret></c:choose>");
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

    public void testCompleteBodylessTagAndRename() {
        assertCompletion("<c:ou<caret>", "c:out", "<c:out value=\"<caret>\"/>");
        assertCompletion("<c:i<caret> test=\"a\">", "c:if", "<c:if<caret> test=\"a\">");
    }

    public void testCompleteElFunction() {
        assertCompletion("${fn:len<caret>}", "fn:length", "${fn:length(<caret>)}");
    }

    public void testCompletePaths() {
        myFixture.addFileToProject("webapp/WEB-INF/inc/header.jsp", "x");
        myFixture.addFileToProject("webapp/js/common.js", "x");
        assertItems("webapp/p1.jsp", "<%@ include file=\"/WEB-INF/inc/<caret>\" %>", "header.jsp");
        assertItems("webapp/p2.jsp", "<jsp:include page=\"WEB-INF/<caret>\"/>", "inc/");
        assertItems("webapp/p3.jsp", "<script src=\"${ctx}/js/<caret>\"></script>", "common.js");
        assertItems("webapp/p4.jsp", "<script src=\"<%=request.getContextPath()%>/js/<caret>\"></script>", "common.js");
    }

    public void testCompleteCustomTags() {
        myFixture.addFileToProject("webapp/WEB-INF/my.tld", "<taglib><uri>http://my/tags</uri>"
                + "<tag><name>box</name><tag-class>a.B</tag-class><body-content>empty</body-content>"
                + "<attribute><name>color</name></attribute><attribute><name>size</name><required>true</required></attribute></tag>"
                + "<function><name>join2</name></function></taglib>");
        myFixture.addFileToProject("webapp/WEB-INF/tags/panel.tag", "<%@ tag body-content=\"scriptless\" %><%@ attribute name=\"title\" required=\"true\" %>");
        myFixture.addFileToProject("webapp/inc/taglibs.jsp",
                "<%@ taglib prefix=\"my\" uri=\"http://my/tags\" %><%@ taglib prefix=\"t\" tagdir=\"/WEB-INF/tags\" %>");
        String include = "<%@ include file=\"/inc/taglibs.jsp\" %>\n";
        assertItems("webapp/c1.jsp", include + "<my:<caret>", "my:box");
        assertItems("webapp/c2.jsp", include + "<t:<caret>", "t:panel");
        assertItems("webapp/c3.jsp", include + "<my:box <caret>", "color", "size");
        assertItems("webapp/c4.jsp", include + "${my:<caret>}", "my:join2");
    }

    // ---- 0.1.8 이동 ----

    public void testCommentedOutFunctionIsIgnored() {
        assertGotoText("<script>\n// function save() {}\n/* function save() {} */\nfunction save(a) {}\nsa<caret>ve();\n</script>", "save(a)");
        myFixture.addFileToProject("js/c.js", "// function old1() {}\nvar u = 'http://a'; function old1(b) {}");
        ((com.intellij.pom.Navigatable) gotoTarget("t9.jsp", "<script>\nol<caret>d1();\n</script>")).navigate(true);
        var editor = com.intellij.openapi.fileEditor.FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertTrue(editor.getDocument().getText().substring(editor.getCaretModel().getOffset()).startsWith("old1(b)"));
    }

    public void testGotoFunctionInIncludedJsp() {
        myFixture.addFileToProject("webapp/inc/header.jsp", "<%@ include file=\"deep.jsp\" %>\n<script src=\"/js/lib.js\"></script>");
        myFixture.addFileToProject("webapp/inc/deep.jsp", "<script>\nfunction common() {}\n</script><%! String esc(String a) { return a; } %>");
        myFixture.addFileToProject("webapp/js/lib.js", "function fromLib() {}");
        String include = "<%@ include file=\"/inc/header.jsp\" %>\n";
        assertEquals("deep.jsp", gotoTarget("webapp/i1.jsp", include + "<script>\ncom<caret>mon();\n</script>").getContainingFile().getName());
        assertEquals("lib.js", gotoTarget("webapp/i2.jsp", include + "<script>\nfrom<caret>Lib();\n</script>").getContainingFile().getName());
        assertEquals("deep.jsp", gotoTarget("webapp/i3.jsp", include + "<%= es<caret>c(\"a\") %>").getContainingFile().getName());
    }

    public void testGotoScriptAndStylesheet() {
        myFixture.addFileToProject("webapp/js/a.js", "x");
        myFixture.addFileToProject("webapp/css/a.css", "x");
        assertGotoFile("webapp/s1.jsp", "<script src=\"${ctx}/js/a<caret>.js?v=1\"></script>", "a.js");
        assertGotoFile("webapp/s2.jsp", "<link rel=\"stylesheet\" href='<%=request.getContextPath()%>/css/a<caret>.css'>", "a.css");
    }

    public void testGotoJavaClass() {
        myFixture.addFileToProject("src/com/a/UserDao.java", "package com.a; class UserDao {}");
        myFixture.addFileToProject("src/com/b/UserDao.java", "package com.b; class UserDao {}");
        for (String text : List.of("<%@ page import=\"java.util.*, com.b.UserDao\" %><% User<caret>Dao d = null; %>",
                "<%@ page import=\"com.b.*\" %><% new User<caret>Dao(); %>", "<% com.b.User<caret>Dao d; %>",
                "<%@ page import=\"com.b.User<caret>Dao\" %>")) {
            PsiElement target = gotoTarget("j.jsp", text);
            assertNotNull(text, target);
            assertTrue(((PsiFile) target).getVirtualFile().getPath().endsWith("com/b/UserDao.java"));
        }
        assertNull(gotoTarget("j.jsp", "<% User<caret>Dao d; %>"));
    }

    /** 대상이 이미 화면에 보이면 스크롤 위치를 유지하고, 안 보일 때만 움직인다. */
    public void testGotoKeepsScrollPositionWhenTargetIsVisible() {
        String filler = "a();\n".repeat(100);
        assertScroll("<script>\n" + filler + "$.post(url).error(function(event, request) {\n  b();\n  alert(req<caret>uest.responseText);\n});\n" + filler + "</script>",
                "request) {", false);
        assertScroll("<script>\nfunction far() {}\n" + filler + "fa<caret>r();\n" + filler + "</script>", "far() {", true);
    }

    /** JS 이동은 다른 플러그인이 처리하므로, 항상 가운데로 스크롤하는 이동 처리기를 흉내 내서 확인한다. */
    public void testGotoInsideScriptFileKeepsScrollPosition() {
        com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler.EP_NAME.getPoint().registerExtension((element, offset, editor) -> {
            PsiFile file = element == null ? null : element.getContainingFile();
            if (file == null || !file.getName().endsWith(".js")) return null;
            return new PsiElement[]{new com.intellij.psi.impl.FakePsiElement() {
                @Override
                public PsiElement getParent() {
                    return file;
                }

                @Override
                public void navigate(boolean requestFocus) {
                    new com.intellij.openapi.fileEditor.OpenFileDescriptor(getProject(), file.getVirtualFile(),
                            file.getText().indexOf("target(")).navigate(requestFocus);
                }
            }};
        }, getTestRootDisposable());
        String filler = "a();\n".repeat(100);
        assertScriptScroll(filler + "function target() {}\na();\na();\ntar<caret>get();\n" + filler, false);
        assertScriptScroll("function target() {}\n" + filler + "tar<caret>get();\n" + filler, true);
    }

    private void assertScriptScroll(String text, boolean scrolls) {
        myFixture.configureByText("s.js", text);
        var editor = myFixture.getEditor();
        com.intellij.testFramework.EditorTestUtil.setEditorVisibleSize(editor, 100, 30);
        var scrolling = editor.getScrollingModel();
        scrolling.disableAnimation();
        scrolling.scrollVertically((editor.getCaretModel().getLogicalPosition().line - 25) * editor.getLineHeight());
        int before = scrolling.getVerticalScrollOffset();
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
        com.intellij.testFramework.PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        assertEquals(text.indexOf("target("), editor.getCaretModel().getOffset());
        assertEquals(scrolls, before != scrolling.getVerticalScrollOffset());
    }

    // ---- 다른 JS 파일의 함수로 이동 ----

    public void testGotoOwnedFunctionInScriptWithRegexLiterals() {
        String declaration = "iKEP.showDialog = function(options) {};";
        String[] scripts = {
                "s.replace(/^\\/*/, '');\n" + declaration,
                "s.replace(/[/*]/g, '');\n" + declaration + "\n/* x */",
                "a = /'/g; b = 'image/*';\n" + declaration,
                "u = /https?:\\/\\//; " + declaration,
                "/* old\n" + declaration + "\n*/",
                "iKEP.showDialog = function showDialog(options) {};",
        };
        for (int i = 0; i < scripts.length; i++) {
            assertGotoDialog("r" + i, "ikep.js", scripts[i], "<script>\ndialog = new iKEP.show<caret>Dialog({ title : 1 });\n</script>");
        }
        String[] pages = {
                "<script>\ns.replace(/^\\/*/, '');\niKEP.show<caret>Dialog({});\n</script>",
                "<script>\nvar s = '${x';\niKEP.show<caret>Dialog({});\n</script>",
                "<a data-fn=\"iKEP.show<caret>Dialog()\">a</a>",
        };
        for (int i = 0; i < pages.length; i++) assertGotoDialog("q" + i, "ikep.js", declaration, pages[i]);
        assertGotoDialog("m", "ikep.min.js", declaration, "<script>\niKEP.show<caret>Dialog({});\n</script>");
    }

    private void assertGotoDialog(String folder, String scriptName, String script, String page) {
        // 프로젝트 전체를 찾으므로 앞에서 만든 파일과 겹치지 않게 함수 이름을 다르게 한다.
        script = script.replace("showDialog", "showDialog_" + folder);
        page = page.replace("Dialog", "Dialog_" + folder);
        PsiFile file = myFixture.addFileToProject(folder + "/webapp/js/" + scriptName, script);
        PsiElement target = gotoTarget(folder + "/webapp/a.jsp", "<script src=\"/js/" + scriptName + "\"></script>\n" + page);
        assertNotNull(script + "\n" + page, target);
        assertEquals(file.getVirtualFile(), target.getContainingFile().getVirtualFile());
    }

    // ---- 0.1.12 ----

    public void testCompleteScriptFunctions() {
        myFixture.addFileToProject("webapp/js/lib.js", "function libSave() {}\nvar iKEP = {};\niKEP.showDialog = function(o) {};\n"
                + "iKEP.showPopup = function() {};\nvar form = { check : function() {}, reset() { } };\n$.ajax({ success : function() {} });");
        String page = "<script src=\"/js/lib.js\"></script>\n<script>\nfunction libLocal() {}\n";
        assertItems("webapp/f1.jsp", page + "lib<caret>\n</script>", "libSave", "libLocal");
        assertItems("webapp/f2.jsp", page + "iKEP.<caret>\n</script>", "showDialog", "showPopup");
        assertFalse(myFixture.getLookupElementStrings().contains("libSave"));
        assertItems("webapp/f3.jsp", page + "form.<caret>\n</script>", "check", "reset");
        assertItems("webapp/f4.jsp", page + "</script><a onclick=\"lib<caret>\">a</a>", "libSave", "libLocal");
        assertItems("webapp/f5.jsp", "<script>\niKEP.<caret>\n</script>", "showDialog", "showPopup");
        assertNoItem("webapp/f6.jsp", page + "s<caret>\n</script>", "success");
        assertNoItem("webapp/f7.jsp", page + "</script><% l<caret> %>", "libSave");
        assertNoItem("webapp/f8.jsp", page + "</script><a title=\"l<caret>\">a</a>", "libSave");

        gotoFile("webapp/f9.jsp", page + "libSa<caret>\n</script>");
        myFixture.completeBasic();
        assertTrue(myFixture.getEditor().getDocument().getText(), myFixture.getEditor().getDocument().getText().contains("libSave()\n"));
    }

    private void assertNoItem(String path, String text, String item) {
        gotoFile(path, text);
        myFixture.completeBasic();
        List<String> actual = myFixture.getLookupElementStrings();
        assertFalse(item, actual != null && actual.contains(item));
        assertFalse(myFixture.getEditor().getDocument().getText().contains(item + "()"));
    }

    public void testGotoMessageKey() {
        myFixture.addFileToProject("src/messages_ko.properties", "# ui.a=x\nui.long = a\\\n ui.a=y\nui.a=A\nui.list.title : T");
        myFixture.addFileToProject("src/messages_en.properties", "ui.a=A");
        assertTargets("webapp/m1.jsp", "<spring:message code=\"ui<caret>.a\"/>", "messages_en.properties:1", "messages_ko.properties:4");
        assertTargets("webapp/m2.jsp", "<c:set var=\"pre\" value=\"ui.list\"/>\n<script>\nvar a = \"<ikep4j:message pre='${pre}' key='ti<caret>tle'/>\";\n</script>",
                "messages_ko.properties:5");
        myFixture.addFileToProject("webapp/outer.jsp", "<c:set var=\"outer\" value=\"ui.list\"/><%@ include file=\"/m3.jsp\" %>");
        assertTargets("webapp/m3.jsp", "<ikep4j:message pre=\"${outer}\" key=\"ti<caret>tle\"/>", "messages_ko.properties:5");
    }

    public void testMissingMessageKeyWarning() {
        myFixture.addFileToProject("src/m.properties", "ui.a=A\nui.list.title=T");
        myFixture.enableInspections(new com.github.codex.jsplite.inspection.JspLiteMessageKeyInspection());
        assertWarnings("<spring:message code=\"ui.a\"/><spring:message code=\"ui.b\"/><spring:message code=\"ui.c\" text=\"c\"/>"
                + "<spring:message code=\"db.a\"/><spring:message code=\"ui.${x}\"/><fmt:message key='ui.d'/>", "ui.b", "ui.d");
        assertWarnings("<c:set var=\"p\" value=\"ui.list\"/><ikep4j:message pre=\"${p}\" key=\"title\"/><ikep4j:message pre=\"${p}\" key=\"name\"/>"
                + "<ikep4j:message pre=\"${unknown}\" key=\"name\"/>", "name");
    }

    public void testGotoCssClass() {
        myFixture.addFileToProject("webapp/css/a.css", "/* .btn */\n.btn-on { }\ndiv .btn, a { background: url(x.btn); }");
        myFixture.addFileToProject("webapp/css/other.css", ".btn {}\n.only { }");
        String link = "<link href=\"/css/a.css\" rel=\"stylesheet\">\n";
        assertTargets("webapp/s1.jsp", link + "<a class=\"x b<caret>tn\">a</a>", "a.css:3");
        assertTargets("webapp/s2.jsp", link + "<style>\n.btn { }\n</style>\n<a class='b<caret>tn'>a</a>", "s2.jsp:3", "a.css:3");
        assertTargets("webapp/s3.jsp", link + "<a class=\"on<caret>ly\">a</a>", "other.css:2");
        assertTargets("webapp/s4.jsp", link + "<a title=\"on<caret>ly\">a</a>");
    }

    public void testGotoModelAttribute() {
        myFixture.addFileToProject("src/AController.java", "class AController {\n void a(Model m) {\n  m.addAttribute(\"user\", 1);\n  return \"user/list\";\n }\n}");
        myFixture.addFileToProject("src/BController.java", "class BController {\n void a() {\n  mav.addObject(\"user\", 1); mav.addObject(\"other\", 1);\n }\n}");
        assertTargets("webapp/user/list.jsp", "<p>${us<caret>er.name}</p>", "AController.java:3");
        assertTargets("webapp/x/x.jsp", "<p>${oth<caret>er}</p>", "BController.java:3");
        assertTargets("webapp/x/y.jsp", "<c:set var=\"other\" value=\"1\"/>\n<p>${oth<caret>er}</p>", "y.jsp");
    }

    public void testIncludeWarnings() {
        myFixture.addFileToProject("webapp/inc/a.jsp", "a");
        myFixture.enableInspections(new com.github.codex.jsplite.inspection.JspLiteIncludeInspection());
        var file = myFixture.addFileToProject("webapp/w.jsp", "<%@ include file=\"/inc/a.jsp\" %><%@ include file=\"/inc/none.jsp\" %><%@ include file=\"w.jsp\" %>"
                + "<jsp:include page=\"/list.do\"/><jsp:include page=\"${p}/b.jsp\"/><jsp:include page=\"/inc/a.jsp?x=1\"/>");
        myFixture.configureFromExistingVirtualFile(file.getVirtualFile());
        assertEquals(List.of("/inc/none.jsp", "w.jsp"), warnings());
    }

    public void testUnescapedElWarningAndFix() {
        myFixture.enableInspections(new com.github.codex.jsplite.inspection.JspLiteUnescapedElInspection());
        String taglib = "<%@ taglib prefix=\"c\" uri=\"http://java.sun.com/jsp/jstl/core\" %>\n";
        assertWarnings(taglib + "<p>${user.name}</p><input value=\"${user.id}\"><c:out value=\"${a}\"/><c:if test=\"${b}\">x</c:if>${empty c}${fn:escapeXml(d)}"
                + "${pageContext.request.contextPath}<c:set var=\"ctx\" value=\"/a\"/>${ctx}${s.index}\n<script>var a = '${e}';</script><%-- ${f} --%>",
                "${user.name}", "${user.id}");
        myFixture.configureByText("t.jsp", taglib + "<p>${us<caret>er.name}</p>");
        myFixture.doHighlighting();
        myFixture.launchAction(myFixture.findSingleIntention("<c:out"));
        myFixture.checkResult(taglib + "<p><c:out value=\"${user.name}\"/></p>");
    }

    private void assertTargets(String path, String text, String... locations) {
        gotoFile(path, text);
        List<String> actual = new java.util.ArrayList<>();
        for (PsiElement target : GotoDeclarationAction.findAllTargetElements(getProject(), myFixture.getEditor(), myFixture.getCaretOffset())) {
            actual.add(((com.intellij.navigation.NavigationItem) target).getPresentation().getLocationString());
        }
        actual.sort(null);
        List<String> expected = new java.util.ArrayList<>(List.of(locations));
        expected.sort(null);
        assertEquals(expected, actual);
    }

    // ---- 호출한 곳 찾기 ----

    public void testUsagesInSameFile() {
        assertUsages("u1.jsp", "<a onclick=\"save('${x}')\">save()</a>\n<script>\nfunction sa<caret>ve(a) { save2(); }\n// save();\nsave(1);\n"
                        + "$('#a').click(save);\nform.save();\nvar h = '<a onclick=\"save(2)\">';\nif (save(3)) { }\n</script>\n${save}\n<% save(); %>",
                "u1.jsp:1", "u1.jsp:5", "u1.jsp:6", "u1.jsp:8", "u1.jsp:9");
    }

    public void testUsagesOfAssignedAndObjectFunctions() {
        assertUsages("u2.jsp", "<script>\nsa<caret>ve = function(a) { };\nsave(1);\n</script>", "u2.jsp:3");
        assertUsages("u3.jsp", "<script>\nvar other = { save : function() {} };\nvar form = { sa<caret>ve : function() {}, b : function() { this.save(); } };\n"
                + "form.save();\nother.save();\nsave();\n</script>", "u3.jsp:3", "u3.jsp:4");
        assertUsages("u4.jsp", "<script>\napp.form.sa<caret>ve = function() {};\napp.form.save();\nb.save();\n</script>", "u4.jsp:3");
        assertUsages("u5.jsp", "<script>\n$.ajax({ suc<caret>cess : function() {} });\na.success();\n</script>");
        assertUsages("u6.jsp", "<%! String es<caret>c(String a) { return a; } %>\n<%= esc(\"b\") %>\n<script>\nesc();\n</script>", "u6.jsp:2");
    }

    public void testUsagesAcrossIncludedPagesAndScripts() {
        myFixture.addFileToProject("webapp/js/page.js", "function init() {\n  common();\n}");
        myFixture.addFileToProject("webapp/list.jsp", "<%@ include file=\"/inc/common.jsp\" %>\n<jsp:include page=\"/inc/body.jsp\"/>\n"
                + "<script src=\"/js/page.js\"></script>\n<script>\ncommon();\n</script>");
        myFixture.addFileToProject("webapp/inc/body.jsp", "<a onclick=\"common()\">a</a>");
        myFixture.addFileToProject("webapp/unrelated.jsp", "<script>\nfunction common() {}\ncommon();\n</script>");
        assertUsages("webapp/inc/common.jsp", "<script>\nfunction com<caret>mon() {}\n</script>", "list.jsp:5", "body.jsp:1", "page.js:2");
    }

    private void assertUsages(String path, String text, String... locations) {
        gotoFile(path, text);
        PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(getProject(), myFixture.getEditor(), myFixture.getCaretOffset());
        List<String> actual = new java.util.ArrayList<>();
        for (PsiElement target : targets) actual.add(((com.intellij.navigation.NavigationItem) target).getPresentation().getLocationString());
        assertEquals(List.of(locations), actual);
    }

    private void assertScroll(String text, String target, boolean scrolls) {
        myFixture.configureByText("t.jsp", text);
        var editor = myFixture.getEditor();
        com.intellij.testFramework.EditorTestUtil.setEditorVisibleSize(editor, 100, 30);
        var scrolling = editor.getScrollingModel();
        scrolling.disableAnimation();
        // 커서 줄이 화면 아래쪽에 오게 둔다.
        scrolling.scrollVertically((editor.getCaretModel().getLogicalPosition().line - 25) * editor.getLineHeight());
        int before = scrolling.getVerticalScrollOffset();
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
        assertEquals(editor.getDocument().getText().indexOf(target), editor.getCaretModel().getOffset());
        int y = editor.offsetToXY(editor.getCaretModel().getOffset()).y;
        assertTrue(scrolling.getVisibleArea().contains(0, y));
        assertEquals(scrolls, before != scrolling.getVerticalScrollOffset());
    }

    // ---- 짝 표시, 자동 닫기, 접기, 구조, 경고 ----

    public void testTagPairHighlight() {
        myFixture.configureByText("t.jsp", "<c:if test=\"${a}\">\n<c:if test=\"${b}\"></c:if>\n</c:i<caret>f>");
        var handler = com.intellij.codeInsight.highlighting.HighlightUsagesHandler.createCustomHandler(myFixture.getEditor(), myFixture.getFile());
        assertNotNull(handler);
        @SuppressWarnings("unchecked")
        var typed = (com.intellij.codeInsight.highlighting.HighlightUsagesHandlerBase<PsiElement>) handler;
        typed.computeUsages(typed.getTargets());
        assertTrue(typed.getReadUsages().contains(com.intellij.openapi.util.TextRange.create(1, 5)));
        assertEquals(2, typed.getReadUsages().size());
    }

    public void testBraceMatching() {
        String text = "<script>\nif (a) { b[\"}\"]; }\n</script>";
        myFixture.configureByText("t.jsp", text);
        myFixture.getEditor().getCaretModel().moveToOffset(text.indexOf('{'));
        assertEquals(text.lastIndexOf('}'),
                com.intellij.codeInsight.highlighting.BraceMatchingUtil.getMatchedBraceOffset(myFixture.getEditor(), true, myFixture.getFile()));
    }

    public void testAutoCloseTag() {
        assertTyped("<c:if test=\"${a}\"<caret>", "<c:if test=\"${a}\"><caret></c:if>");
        assertTyped("<div>\n<div class=\"a\"<caret>\n</div>", "<div>\n<div class=\"a\"><caret></div>\n</div>");
        assertTyped("<c:if test=\"a\"<caret>x</c:if>", "<c:if test=\"a\"><caret>x</c:if>");
        assertTyped("<br<caret>", "<br><caret>");
        assertTyped("<c:out value=\"a\"/<caret>", "<c:out value=\"a\"/><caret>");
        assertTyped("<script>\nif (a <caret>\n</script>", "<script>\nif (a ><caret>\n</script>");
        assertTyped("<% if (a <caret> %>", "<% if (a ><caret> %>");
    }

    public void testFolding() {
        myFixture.configureByText("t.jsp", "<%--\na\n--%>\n<%\nint a;\n%>\n<c:if test=\"${a}\">\nb\n</c:if>\n<script>\nfunction save() {\n}\n</script>\n<c:if test=\"a\">one line</c:if>");
        com.intellij.testFramework.EditorTestUtil.buildInitialFoldingsInBackground(myFixture.getEditor());
        List<String> placeholders = new java.util.ArrayList<>();
        for (var region : myFixture.getEditor().getFoldingModel().getAllFoldRegions()) placeholders.add(region.getPlaceholderText());
        assertEquals(List.of("<%--...--%>", "<%...%>", "...", "...", "{...}"), placeholders);
    }

    public void testStructureView() {
        myFixture.configureByText("t.jsp", "<%! String esc(String a) { return a; } %>\n<script>\nfunction save(a) { if (a) { } }\n"
                + "var form = { submit : function() { $.ajax({ success : function(r) { } }); }, reset() { } };\n"
                + "var arrow = (a) => { };\nform.init = async function() { };\n$(function() { });\nfoo(1, function() { });\n</script>");
        myFixture.testStructureView(view -> {
            List<String> names = new java.util.ArrayList<>();
            for (var child : view.getTreeModel().getRoot().getChildren()) names.add(child.getPresentation().getPresentableText());
            assertEquals(List.of("esc()", "save()", "submit()", "reset()", "arrow()", "init()"), names);
        });
    }

    public void testUnclosedTagWarning() {
        myFixture.enableInspections(new com.github.codex.jsplite.inspection.JspLiteUnclosedTagInspection());
        assertWarnings("<c:if test=\"a\"><c:forEach items=\"a\"></c:if></c:when><o:p><div>", "c:forEach", "c:when");
        assertWarnings("<c:if test=\"a\"><div></c:if><c:if test=\"a\"></div></c:if><c:out value=\"a\"/><c:set var=\"a\" value=\"<c:out value='b'/>\"/>");
        assertWarnings("<script>\n//<c:if test=\"${a}\">\na();\n//</c:if>\n</script>\n<%-- <c:if test=\"a\"> --%>\n<% String s = \"<c:if>\"; // <c:if> %>");
        assertWarnings("<option <c:if test=\"${a}\">selected</c:if>>a</option><p class=\"<c:if test=\"${a}\">on</c:if>\">");
    }

    // ---- JSP 주석 ----

    public void testLineCommentUsesJspCommentForJspCode() {
        assertToggle("<c:if test=\"a\">", "<%--<c:if test=\"a\">--%>");
        assertToggle("<p>${name}</p>", "<%--<p>${name}</p>--%>");
        assertToggle("<p>a</p>", "<!--<p>a</p>-->");
        assertAction(IdeActions.ACTION_COMMENT_LINE, "<script>\n<caret><c:if test=\"a\">\n</script>", "<script>\n<%--<c:if test=\"a\">--%>\n</script>");
        assertAction(IdeActions.ACTION_COMMENT_LINE, "<script>\n<caret>var a = '${b}';\n</script>", "<script>\n//var a = '${b}';\n</script>");
        assertAction(IdeActions.ACTION_COMMENT_LINE, "<selection><p>a</p>\n<p>${b}</p></selection>", "<!--<p>a</p>-->\n<%--<p>${b}</p>--%>");
    }

    public void testBlockCommentUsesJspCommentForJspCode() {
        assertAction(IdeActions.ACTION_COMMENT_BLOCK, "<selection><c:out value=\"a\"/></selection>", "<%--<c:out value=\"a\"/>--%>");
        assertAction(IdeActions.ACTION_COMMENT_BLOCK, "<selection><%--<c:out value=\"a\"/>--%></selection>", "<c:out value=\"a\"/>");
        assertAction(IdeActions.ACTION_COMMENT_BLOCK, "<selection><b>a</b></selection>", "<!--<b>a</b>-->");
    }

    private void assertToggle(String plain, String commented) {
        assertAction(IdeActions.ACTION_COMMENT_LINE, plain, commented);
        assertAction(IdeActions.ACTION_COMMENT_LINE, commented, plain);
    }

    private void assertTyped(String before, String after) {
        myFixture.configureByText("t.jsp", before);
        myFixture.type('>');
        myFixture.checkResult(after);
    }

    private void assertWarnings(String text, String... names) {
        myFixture.configureByText("t.jsp", text);
        assertEquals(List.of(names), warnings());
    }

    private List<String> warnings() {
        List<String> actual = new java.util.ArrayList<>();
        for (var info : myFixture.doHighlighting(com.intellij.lang.annotation.HighlightSeverity.WARNING)) actual.add(info.getText());
        return actual;
    }

    private void assertItems(String path, String text, String... items) {
        gotoFile(path, text);
        myFixture.completeBasic();
        List<String> actual = myFixture.getLookupElementStrings();
        if (actual == null) {
            // 후보가 하나면 바로 입력된다.
            int caret = myFixture.getCaretOffset();
            String inserted = myFixture.getEditor().getDocument().getText();
            assertTrue(inserted, items.length == 1 && inserted.substring(Math.max(0, text.indexOf("<caret>") - 3), Math.min(inserted.length(), caret + 40)).contains(items[0]));
            return;
        }
        assertTrue(List.of(items) + " not in " + actual, actual.containsAll(List.of(items)));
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
        gotoFile(path, text);
        return GotoDeclarationAction.findTargetElement(getProject(), myFixture.getEditor(), myFixture.getCaretOffset());
    }

    private void gotoFile(String path, String text) {
        VirtualFile existing = myFixture.findFileInTempDir(path);
        if (existing != null) {
            myFixture.saveText(existing, text);
        } else {
            existing = myFixture.addFileToProject(path, text).getVirtualFile();
        }
        myFixture.configureFromExistingVirtualFile(existing);
    }
}
