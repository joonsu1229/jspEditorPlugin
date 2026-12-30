package com.github.codex.jsplite.completion;

import com.github.codex.jsplite.JspLiteFileType;
import com.github.codex.jsplite.lexer.JspLiteTokenTypes;
import com.github.codex.jsplite.project.JspLiteProjectFiles;
import com.github.codex.jsplite.project.JspLiteTagLibrary;
import com.github.codex.jsplite.structure.JspLiteStructure;
import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.PsiUtilCore;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class JspLiteCompletionContributor extends CompletionContributor {
    private static final int CONTEXT_LIMIT = 180;
    private static final Pattern DIRECTIVE_START = Pattern.compile("<%@\\s*\\w*$");
    private static final Pattern TAG_START = Pattern.compile("<(/?)([\\w:-]*)$");
    private static final Pattern OPEN_TAG = Pattern.compile("<([\\w-]+:[\\w.-]+)\\s(?:[^<>\"']|\"[^\"]*\"|'[^']*')*$");
    private static final Pattern PATH_VALUE = Pattern.compile(
            "(?:<%@\\s*(include)\\b[^>]*?\\bfile|<jsp:(include|forward)\\b[^>]*?\\bpage|<(script)\\b[^>]*?\\bsrc|<(link)\\b[^>]*?\\bhref)"
                    + "\\s*=\\s*([\"'])((?:(?!\\5)[^<>]|<%.*?%>)*)$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern EL_FUNCTION = Pattern.compile("(\\w+):\\w*$");
    private static final Pattern EVENT_ATTRIBUTE = Pattern.compile("\\son\\w+\\s*=\\s*([\"'])(?:(?!\\1).)*$", Pattern.DOTALL);
    private static final Pattern MEMBER = Pattern.compile("([A-Za-z_$][\\w$]*)\\s*\\.\\s*[\\w$]*$");
    private static final Pattern SNIPPET_START = Pattern.compile("(?:<%?[=!-]*|\\$\\{?)$");

    private static final List<String> DIRECTIVES = List.of(
            "<%@ page contentType=\"text/html; charset=UTF-8\" pageEncoding=\"UTF-8\" %>",
            "<%@ include file=\"\" %>",
            "<%@ taglib prefix=\"c\" uri=\"http://java.sun.com/jsp/jstl/core\" %>",
            "<%@ taglib prefix=\"fmt\" uri=\"http://java.sun.com/jsp/jstl/fmt\" %>",
            "<%@ taglib prefix=\"fn\" uri=\"http://java.sun.com/jsp/jstl/functions\" %>"
    );

    private static final List<String> EL_OBJECTS = List.of(
            "pageContext", "pageScope", "requestScope", "sessionScope", "applicationScope",
            "param", "paramValues", "header", "headerValues", "cookie", "initParam"
    );

    private static final List<String> DIRECTIVE_ATTRIBUTES = List.of(
            "contentType", "pageEncoding", "language", "import", "session", "buffer", "autoFlush",
            "isThreadSafe", "info", "errorPage", "isErrorPage", "isELIgnored", "deferredSyntaxAllowedAsLiteral",
            "trimDirectiveWhitespaces", "file", "prefix", "uri", "tagdir"
    );

    private static final List<String> ATTRIBUTES = List.of(
            "id", "class", "style", "name", "value", "type", "href", "src", "alt", "title",
            "method", "action", "for", "page", "file", "test", "items", "var", "begin", "end", "step", "scope"
    );

    @Override
    public void fillCompletionVariants(@NotNull CompletionParameters parameters, @NotNull CompletionResultSet result) {
        if (parameters.getOriginalFile().getFileType() != JspLiteFileType.INSTANCE) {
            super.fillCompletionVariants(parameters, result);
            return;
        }

        Document document = parameters.getEditor().getDocument();
        CharSequence text = document.getCharsSequence();
        int offset = Math.max(0, Math.min(parameters.getOffset(), text.length()));
        String before = text.subSequence(Math.max(0, offset - CONTEXT_LIMIT), offset).toString();

        Matcher path = PATH_VALUE.matcher(before);
        if (path.find()) {
            if (!insideEl(path.group(6))) {
                addPaths(result, parameters.getOriginalFile(), path);
                result.stopHere();
                return;
            }
        }

        Matcher directive = DIRECTIVE_START.matcher(before);
        if (directive.find()) {
            addAll(result.withPrefixMatcher(directive.group()), DIRECTIVES, "JSP directive");
        }
        if (insideDirective(before)) {
            addAll(result, DIRECTIVE_ATTRIBUTES, "JSP directive attribute");
            return;
        }

        if (insideEl(before)) {
            addFunctions(result, parameters.getOriginalFile(), before);
            addAll(result, EL_OBJECTS, "EL implicit object");
            addAll(result, List.of("empty", "not", "and", "or", "eq", "ne", "lt", "le", "gt", "ge"), "EL operator");
            return;
        }

        if (isScriptPosition(parameters, text, offset, before) && addScriptFunctions(parameters, result, before)) return;

        Matcher tagStart = TAG_START.matcher(before);
        if (tagStart.find()) {
            boolean closing = !tagStart.group(1).isEmpty();
            // 기본 접두어는 ':' 뒤만 잡으므로 "c:fo" 전체를 접두어로 지정해야 "c:c:forEach"처럼 중복되지 않는다.
            CompletionResultSet tagResult = result.withPrefixMatcher(tagStart.group(2));
            boolean nameOnly = followedByTagContent(text, offset);
            JspLiteTagLibrary.visibleIn(parameters.getOriginalFile()).forEach((prefix, library) -> library.tags().forEach((name, tag) ->
                    addTag(tagResult, prefix + ":" + name, tag, closing, nameOnly)));
        }

        Matcher openTag = OPEN_TAG.matcher(before);
        if (openTag.find()) {
            JspLiteTagLibrary.Tag tag = tagNamed(parameters.getOriginalFile(), openTag.group(1));
            if (tag != null) {
                addAll(result, tag.attributes(), openTag.group(1));
                return;
            }
        }
        if (insideTag(before)) {
            addAll(result, ATTRIBUTES, "Attribute");
        }

        Matcher snippet = SNIPPET_START.matcher(before);
        addAll(snippet.find() ? result.withPrefixMatcher(snippet.group()) : result,
                List.of("<% %>", "<%= %>", "<%! %>", "<%-- --%>", "${}"), "JSP snippet");
    }

    /** 스크립트 블록이나 onclick 같은 이벤트 속성에서 이름을 입력하는 중인지. */
    private static boolean isScriptPosition(CompletionParameters parameters, CharSequence text, int offset, String before) {
        IElementType type = PsiUtilCore.getElementType(parameters.getPosition());
        if (type == JspLiteTokenTypes.HTML_STRING) return EVENT_ATTRIBUTE.matcher(before).find();
        if (type != JspLiteTokenTypes.FUNCTION && type != JspLiteTokenTypes.VARIABLE && type != JspLiteTokenTypes.PROPERTY
                && type != JspLiteTokenTypes.PARAMETER && type != JspLiteTokenTypes.IDENTIFIER) return false;
        // 스크립틀릿 안은 자바다.
        for (int i = offset - 1; i > 0; i--) {
            if (text.charAt(i - 1) == '%' && text.charAt(i) == '>') return true;
            if (text.charAt(i - 1) == '<' && text.charAt(i) == '%') return false;
        }
        return true;
    }

    /** 현재 파일, include된 파일, 연결된 JS의 함수. "app."까지 입력했으면 app의 함수만 넣고 true를 돌려준다. */
    private static boolean addScriptFunctions(CompletionParameters parameters, CompletionResultSet result, String before) {
        PsiFile file = parameters.getOriginalFile();
        Matcher member = MEMBER.matcher(before);
        String owner = member.find() ? member.group(1) : null;
        Map<String, String> names = new LinkedHashMap<>();
        collectFunctions(JspLiteStructure.of(file).functions(), owner, file.getName(), names);
        Set<VirtualFile> related = new LinkedHashSet<>(JspLiteProjectFiles.includedFiles(file));
        related.addAll(JspLiteProjectFiles.linkedScripts(file));
        for (VirtualFile other : related) collectFunctions(other, owner, names);
        if (owner != null && names.isEmpty() && parameters.getInvocationCount() > 0 && !DumbService.isDumb(file.getProject())) {
            // 레이아웃에서 불러오는 공통 JS처럼 이 화면에 연결이 안 보이면 직접 Ctrl+Space를 눌렀을 때만 프로젝트에서 찾는다.
            for (VirtualFile script : FilenameIndex.getAllFilesByExt(file.getProject(), "js", GlobalSearchScope.projectScope(file.getProject()))) {
                if (JspLiteProjectFiles.textOf(script).contains(owner)) collectFunctions(script, owner, names);
            }
        }
        names.forEach((name, location) -> result.addElement(LookupElementBuilder.create(name)
                .withInsertHandler((context, item) -> {
                    CharSequence text = context.getDocument().getCharsSequence();
                    int tail = context.getTailOffset();
                    if (tail < text.length() && text.charAt(tail) == '(') return;
                    context.getDocument().insertString(tail, "()");
                    context.getEditor().getCaretModel().moveToOffset(tail + 1);
                })
                .withTypeText(location, true)
                .withIcon(AllIcons.Nodes.Function)));
        return owner != null && !names.isEmpty();
    }

    private static void collectFunctions(VirtualFile file, String owner, Map<String, String> names) {
        ProgressManager.checkCanceled();
        if (file.getName().endsWith(".min.js")) return;
        collectFunctions(JspLiteProjectFiles.functionsOf(file), owner, file.getName(), names);
    }

    private static void collectFunctions(List<JspLiteStructure.Function> functions, String owner, String location, Map<String, String> names) {
        for (JspLiteStructure.Function function : functions) {
            if (!function.java() && Objects.equals(owner, function.owner())) names.putIfAbsent(function.name(), location);
        }
    }

    private static boolean insideDirective(String before) {
        int open = before.lastIndexOf("<%@");
        return open >= 0 && open > before.lastIndexOf("%>");
    }

    private static void addAll(CompletionResultSet result, List<String> values, String type) {
        for (String value : values) {
            result.addElement(LookupElementBuilder.create(value).withTypeText(type, true).withIcon(AllIcons.FileTypes.Html));
        }
    }

    /** 이미 완성된 태그의 이름을 고치는 중이면 뒤에 속성이나 '>'가 남아 있다. */
    private static boolean followedByTagContent(CharSequence text, int offset) {
        for (int i = offset; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' || c == '<') return false;
            if (c == '>' || c == '=') return true;
        }
        return false;
    }

    private static JspLiteTagLibrary.Tag tagNamed(PsiFile file, String name) {
        int colon = name.indexOf(':');
        JspLiteTagLibrary library = JspLiteTagLibrary.visibleIn(file).get(name.substring(0, colon));
        return library == null ? null : library.tags().get(name.substring(colon + 1));
    }

    private static void addTag(CompletionResultSet result, String name, JspLiteTagLibrary.Tag tag, boolean closing, boolean nameOnly) {
        String attribute = tag.mainAttribute().isEmpty() ? "" : " " + tag.mainAttribute() + "=\"\"";
        String insert;
        int caret;
        if (nameOnly) {
            insert = name;
            caret = insert.length();
        } else if (closing) {
            insert = name + ">";
            caret = insert.length();
        } else {
            insert = name + attribute + (tag.hasBody() ? "></" + name + ">" : "/>");
            caret = !attribute.isEmpty() ? name.length() + attribute.length() - 1 : tag.hasBody() ? name.length() + 1 : insert.length();
        }
        result.addElement(LookupElementBuilder.create(name)
                .withInsertHandler((context, item) -> {
                    context.getDocument().replaceString(context.getStartOffset(), context.getTailOffset(), insert);
                    context.getEditor().getCaretModel().moveToOffset(context.getStartOffset() + caret);
                })
                .withTypeText("JSP/JSTL tag", true)
                .withIcon(AllIcons.Nodes.Tag));
    }

    private static void addFunctions(CompletionResultSet result, PsiFile file, String before) {
        Matcher typed = EL_FUNCTION.matcher(before);
        CompletionResultSet functions = typed.find() ? result.withPrefixMatcher(typed.group()) : result;
        JspLiteTagLibrary.visibleIn(file).forEach((prefix, library) -> {
            for (String function : library.functions()) {
                functions.addElement(LookupElementBuilder.create(prefix + ":" + function)
                        .withInsertHandler((context, item) -> {
                            context.getDocument().insertString(context.getTailOffset(), "()");
                            context.getEditor().getCaretModel().moveToOffset(context.getTailOffset() - 1);
                        })
                        .withTypeText("EL function", true)
                        .withIcon(AllIcons.Nodes.Function));
            }
        });
    }

    /** 입력한 폴더 바로 아래만 읽으므로 프로젝트 크기와 관계없이 빠르다. */
    private static void addPaths(CompletionResultSet result, PsiFile file, Matcher path) {
        VirtualFile current = JspLiteProjectFiles.virtualFile(file);
        if (current == null || current.getParent() == null) return;
        String typed = path.group(6);
        boolean dynamic = !JspLiteProjectFiles.staticPart(typed).equals(typed.trim());
        String value = JspLiteProjectFiles.staticPart(typed);
        int slash = value.lastIndexOf('/');
        String folder = value.substring(0, slash + 1);
        Set<String> extensions = path.group(3) != null ? Set.of("js") : path.group(4) != null ? Set.of("css")
                : Set.of("jsp", "jspf", "html", "htm", "do");

        List<VirtualFile> bases = folder.startsWith("/") || dynamic ? JspLiteProjectFiles.webRoots(current) : List.of(current.getParent());
        CompletionResultSet names = result.withPrefixMatcher(value.substring(slash + 1));
        for (VirtualFile base : bases) {
            VirtualFile directory = base.findFileByRelativePath(folder.startsWith("/") ? folder.substring(1) : folder);
            if (directory == null || !directory.isDirectory()) continue;
            for (VirtualFile child : directory.getChildren()) {
                String extension = child.getExtension();
                if (child.isDirectory()) {
                    names.addElement(LookupElementBuilder.create(child.getName() + "/").withIcon(AllIcons.Nodes.Folder)
                            .withInsertHandler((context, item) -> AutoPopupController.getInstance(context.getProject())
                                    .scheduleAutoPopup(context.getEditor())));
                } else if (extension != null && extensions.contains(extension.toLowerCase()) && !child.equals(current)) {
                    names.addElement(LookupElementBuilder.create(child.getName()).withIcon(child.getFileType().getIcon()));
                }
            }
        }
    }

    private static boolean insideEl(String before) {
        int dollar = Math.max(before.lastIndexOf("${"), before.lastIndexOf("#{"));
        int close = before.lastIndexOf('}');
        return dollar >= 0 && dollar > close;
    }

    private static boolean insideTag(String before) {
        int open = before.lastIndexOf('<');
        int close = before.lastIndexOf('>');
        return open > close;
    }
}
