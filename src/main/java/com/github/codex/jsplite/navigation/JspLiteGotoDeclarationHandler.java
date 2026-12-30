package com.github.codex.jsplite.navigation;

import com.github.codex.jsplite.JspLiteFileType;
import com.github.codex.jsplite.lexer.JspLiteLexer;
import com.github.codex.jsplite.lexer.JspLiteTokenTypes;
import com.github.codex.jsplite.project.JspLiteMessages;
import com.github.codex.jsplite.project.JspLiteProjectFiles;
import com.github.codex.jsplite.structure.JspLiteStructure;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.impl.FakePsiElement;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.PsiUtilCore;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class JspLiteGotoDeclarationHandler implements GotoDeclarationHandler {
    private static final long SEARCH_TIMEOUT_NANOS = 5_000_000_000L;
    private static final int MAX_PRESENTABLE_LENGTH = 100;
    private static final int ATTRIBUTE_SCAN_LIMIT = 500;
    private static final Pattern SCRIPT_ATTRIBUTE = Pattern.compile(
            "\\son[a-z]+\\s*=\\s*(['\"])|\\shref\\s*=\\s*(['\"])\\s*javascript:",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern FUNCTION_DECLARATION = Pattern.compile(
            "(?:\\bfunction\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\s*\\()"
                    + "|(?:\\b(?:var|let|const)\\s+)?([A-Za-z_$][A-Za-z0-9_$]*)\\s*=\\s*function\\s*\\("
                    + "|(?:\\b(?:var|let|const)\\s+)([A-Za-z_$][A-Za-z0-9_$]*)\\s*=\\s*(?:async\\s*)?\\([^;{}]*\\)\\s*=>"
                    + "|(?:\\b(?:var|let|const)\\s+)([A-Za-z_$][A-Za-z0-9_$]*)\\s*=\\s*(?:async\\s*)?[A-Za-z_$][A-Za-z0-9_$]*\\s*=>"
                    + "|(?:\\bwindow\\.([A-Za-z_$][A-Za-z0-9_$]*)\\s*=\\s*function\\s*\\()"
                    + "|(?:\\b[A-Za-z_$][A-Za-z0-9_$]*\\.([A-Za-z_$][A-Za-z0-9_$]*)\\s*=\\s*function\\s*\\()"
                    + "|(?:\\b[A-Za-z_$][A-Za-z0-9_$]*\\.prototype\\.([A-Za-z_$][A-Za-z0-9_$]*)\\s*=\\s*function\\s*\\()"
                    + "|(?:\\b([A-Za-z_$][A-Za-z0-9_$]*)\\s*:\\s*function\\s*\\()"
                    + "|(?:\\b['\"]([A-Za-z_$][A-Za-z0-9_$]*)['\"]\\s*:\\s*function\\s*\\()"
                    + "|(?:\\b([A-Za-z_$][A-Za-z0-9_$]*)\\s*:\\s*(?:async\\s*)?\\([^;{}]*\\)\\s*=>)"
                    + "|(?:\\b['\"]([A-Za-z_$][A-Za-z0-9_$]*)['\"]\\s*:\\s*(?:async\\s*)?\\([^;{}]*\\)\\s*=>)"
                    // 메서드 축약형. 인자에 괄호가 있으면 foo(1, function(r) { 같은 호출문이므로 제외한다.
                    + "|(?:\\b([A-Za-z_$][A-Za-z0-9_$]*)\\s*\\([^()]*\\)\\s*\\{)"
    );
    /** 뒤에 객체 리터럴의 메서드 값이 오는지. */
    private static final Pattern METHOD_VALUE = Pattern.compile(
            "\\s*(?::\\s*(?:async\\s*)?(?:function\\b|\\([^;{}]*\\)\\s*=>|[A-Za-z_$][A-Za-z0-9_$]*\\s*=>)|\\([^()]*\\)\\s*\\{)"
    );
    private static final Pattern VARIABLE_DECLARATION = Pattern.compile("\\b(?:var|let|const)\\s+([^;]+)");
    private static final Pattern FUNCTION_PARAMETERS = Pattern.compile(
            "\\bfunction(?:\\s+[A-Za-z_$][A-Za-z0-9_$]*)?\\s*\\(([^)]*)\\)"
    );
    private static final Pattern JSP_VAR_ATTRIBUTE = Pattern.compile(
            "\\bvar\\s*=\\s*(['\"])([A-Za-z_$][A-Za-z0-9_$]*)\\1",
            Pattern.CASE_INSENSITIVE
    );

    @Override
    public PsiElement @Nullable [] getGotoDeclarationTargets(@Nullable PsiElement sourceElement, int offset, Editor editor) {
        if (sourceElement == null) return null;
        PsiFile file = sourceElement.getContainingFile();
        if (file == null || file.getFileType() != JspLiteFileType.INSTANCE) return null;

        PsiFile linked = linkedFileAt(file, sourceElement, offset);
        if (linked != null) return new PsiElement[]{linked};

        // 주석을 지운 텍스트로 찾아야 주석 처리된 옛 함수로 이동하지 않는다.
        JspLiteStructure structure = JspLiteStructure.of(file);
        String text = structure.textWithoutComments();
        PsiElement[] named = namedTargets(file, sourceElement, text, offset);
        if (named != null) return named;
        Area area = areaAt(text, sourceElement, offset);
        if (area == Area.NONE) return qualifiedCallTargets(file, offset);
        for (JspLiteStructure.Function function : structure.functions()) {
            // 선언 위에서는 반대로 호출한 곳을 보여준다.
            if (offset >= function.nameOffset() && offset <= function.nameOffset() + function.name().length()) {
                PsiElement[] usages = usagesOf(file, text, function);
                if (usages != null) return usages;
                break;
            }
        }
        if (area == Area.JAVA || area == Area.IMPORT) {
            VirtualFile javaClass = JspLiteJavaClasses.find(file, text, offset);
            PsiFile target = javaClass == null ? null : PsiManager.getInstance(file.getProject()).findFile(javaClass);
            if (target != null) return new PsiElement[]{target};
            if (area == Area.IMPORT) return null;
        }
        SymbolAtOffset symbol = symbolAt(text, offset);
        if (symbol == null || (area == Area.STRING && symbol.includeVariables())) return null;

        long deadline = System.nanoTime() + SEARCH_TIMEOUT_NANOS;
        if (area == Area.EL && symbol.includeVariables()) {
            int variableOffset = jspVariableDeclarationOffset(text, symbol.lookupName(), symbol.start(), deadline);
            if (variableOffset >= 0) return new PsiElement[]{new OffsetNavigationElement(file, variableOffset, symbol.lookupName())};
        }
        int targetOffset = declarationOffset(text, symbol.owner(), symbol.lookupName(), symbol.start(), symbol.includeVariables(), deadline);
        if (targetOffset >= 0) {
            return new PsiElement[]{new OffsetNavigationElement(file, targetOffset, symbol.lookupName())};
        }
        boolean searchScripts = area == Area.SCRIPT || area == Area.STRING;
        PsiElement externalTarget = externalDeclaration(file, symbol, searchScripts, deadline);
        if (externalTarget != null) return new PsiElement[]{externalTarget};
        return area == Area.EL && symbol.includeVariables()
                ? targets(file, symbol.lookupName(), JspLiteModelAttributes.find(file, symbol.lookupName(), deadline)) : null;
    }

    /** 태그 속성값에 적힌 메시지 키나 CSS 클래스. */
    private static PsiElement @Nullable [] namedTargets(PsiFile file, PsiElement element, String text, int offset) {
        IElementType type = PsiUtilCore.getElementType(element);
        if (type != JspLiteTokenTypes.HTML_STRING && type != JspLiteTokenTypes.STRING) return null;
        JspLiteMessages.Use message = messageAt(file, offset, JspLiteProjectFiles.variables(file));
        // 접두어 변수를 이 파일을 include하는 화면에서 정했을 수도 있다.
        if (message != null && message.keys().isEmpty()) message = messageAt(file, offset, JspLiteProjectFiles.relatedVariables(file));
        if (message != null) {
            List<JspLiteUsages.Usage> found = new ArrayList<>();
            for (JspLiteMessages.Location location : JspLiteMessages.find(file.getProject(), message.keys())) {
                found.add(new JspLiteUsages.Usage(location.file(), JspLiteProjectFiles.textOf(location.file()), location.offset()));
            }
            return targets(file, message.range().substring(text), found);
        }
        return targets(file, "", JspLiteStyleClasses.find(file, text, offset, System.nanoTime() + SEARCH_TIMEOUT_NANOS));
    }

    private static @Nullable JspLiteMessages.Use messageAt(PsiFile file, int offset, Map<String, String> variables) {
        for (JspLiteMessages.Use use : JspLiteMessages.uses(file, variables)) {
            if (use.range().containsOffset(offset)) return use;
        }
        return null;
    }

    /** data-* 속성이나 주석처럼 스크립트가 아닌 곳이라도 app.save( 형태면 JS 함수 호출로 보고 찾는다. */
    private static PsiElement @Nullable [] qualifiedCallTargets(PsiFile file, int offset) {
        String text = file.getText();
        NameAtOffset name = text.isEmpty() ? null : nameAt(text, offset);
        if (name == null || !looksLikeCall(text, name.end())) return null;
        SymbolAtOffset symbol = symbolAt(text, offset);
        if (symbol == null || symbol.owner().isBlank()) return null;
        PsiElement target = externalDeclaration(file, symbol, true, System.nanoTime() + SEARCH_TIMEOUT_NANOS);
        return target == null ? null : new PsiElement[]{target};
    }

    private static PsiElement @Nullable [] usagesOf(PsiFile file, String text, JspLiteStructure.Function function) {
        return targets(file, function.name(), JspLiteUsages.find(file, text, function, System.nanoTime() + SEARCH_TIMEOUT_NANOS));
    }

    private static PsiElement @Nullable [] targets(PsiFile file, String name, List<JspLiteUsages.Usage> usages) {
        List<PsiElement> targets = new ArrayList<>();
        PsiManager psiManager = PsiManager.getInstance(file.getProject());
        VirtualFile current = JspLiteProjectFiles.virtualFile(file);
        for (JspLiteUsages.Usage usage : usages) {
            PsiFile usageFile = usage.file().equals(current) ? file : psiManager.findFile(usage.file());
            if (usageFile != null) {
                targets.add(new OffsetNavigationElement(usageFile, usage.offset(), name, usage.lineText(),
                        usage.file().getName() + ":" + usage.line()));
            }
        }
        return targets.isEmpty() ? null : targets.toArray(PsiElement.EMPTY_ARRAY);
    }

    private enum Area { NONE, SCRIPT, STRING, JAVA, IMPORT, EL }

    /** 일반 텍스트나 태그에서 프로젝트 전체 JS를 뒤지지 않도록 심볼을 찾을 만한 위치인지 먼저 가린다. */
    private static Area areaAt(String text, PsiElement element, int offset) {
        IElementType type = PsiUtilCore.getElementType(element);
        if (type == JspLiteTokenTypes.HTML_STRING) {
            if (isInside(text, offset, "<%@", "%>")) return Area.IMPORT;
            return isScriptAttribute(text, offset) ? Area.STRING : Area.NONE;
        }
        if (type != JspLiteTokenTypes.STRING && type != JspLiteTokenTypes.FUNCTION && type != JspLiteTokenTypes.VARIABLE
                && type != JspLiteTokenTypes.PARAMETER && type != JspLiteTokenTypes.PROPERTY && type != JspLiteTokenTypes.IDENTIFIER) {
            return Area.NONE;
        }
        if (isInside(text, offset, "<%", "%>")) return Area.JAVA;
        if (isInsideEl(text, offset, "${") || isInsideEl(text, offset, "#{")) return Area.EL;
        return type == JspLiteTokenTypes.STRING ? Area.STRING : Area.SCRIPT;
    }

    /** 닫히지 않은 "${"가 다음 줄의 스크립트까지 EL로 만들지 않게 같은 줄에서만 본다. */
    private static boolean isInsideEl(String text, int offset, String open) {
        return isInside(text, offset, open, "}") && text.lastIndexOf(open, offset) > text.lastIndexOf('\n', offset - 1);
    }

    private static boolean isInside(String text, int offset, String open, String close) {
        int openAt = text.lastIndexOf(open, offset);
        if (openAt < 0) return false;
        int closeAt = text.indexOf(close, openAt);
        return closeAt < 0 || closeAt >= offset;
    }

    /** onclick="..." 또는 href="javascript:..." 안인지. */
    static boolean isScriptAttribute(String text, int offset) {
        int tagStart = Math.max(text.lastIndexOf('<', offset), 0);
        // 속성값 안에 JSP/EL이 섞이면 '<'가 태그 시작이 아닐 수 있어 조금 더 앞에서부터 본다.
        int from = Math.max(0, tagStart - ATTRIBUTE_SCAN_LIMIT);
        Matcher matcher = SCRIPT_ATTRIBUTE.matcher(text).region(from, Math.min(text.length(), offset + 1));
        while (matcher.find()) {
            int group = matcher.group(1) != null ? 1 : 2;
            int valueStart = matcher.end(group);
            int valueEnd = attributeEnd(text, valueStart, matcher.group(group).charAt(0));
            if (offset >= valueStart && offset < valueEnd) return true;
        }
        return false;
    }

    private static int attributeEnd(String text, int start, char quote) {
        for (int i = start; i < text.length(); i++) {
            if (text.startsWith("<%", i)) {
                int close = text.indexOf("%>", i);
                if (close < 0) return text.length();
                i = close + 1;
            } else if (text.startsWith("${", i)) {
                int close = text.indexOf('}', i);
                if (close < 0) return text.length();
                i = close;
            } else if (text.charAt(i) == quote) {
                return i;
            }
        }
        return text.length();
    }

    /** include, forward, script src, link href 값 위라면 그 파일. */
    private static @Nullable PsiFile linkedFileAt(PsiFile file, PsiElement element, int offset) {
        VirtualFile current = JspLiteProjectFiles.virtualFile(file);
        if (current == null || PsiUtilCore.getElementType(element) != JspLiteTokenTypes.HTML_STRING) return null;
        JspLiteProjectFiles.Facts facts = JspLiteProjectFiles.factsOf(file);
        VirtualFile target = null;
        for (JspLiteProjectFiles.Link include : facts.includes()) {
            // 경로 일부가 실행 시점에 정해지면 정적으로 찾을 수 없다.
            if (include.contains(offset) && !include.dynamic()) target = JspLiteProjectFiles.resolve(file.getProject(), current, include.path());
        }
        for (JspLiteProjectFiles.Link resource : facts.resources()) {
            if (resource.contains(offset)) target = JspLiteProjectFiles.resolveResource(file.getProject(), current, resource.path());
        }
        return target == null || target.isDirectory() ? null : PsiManager.getInstance(file.getProject()).findFile(target);
    }

    private static @Nullable SymbolAtOffset symbolAt(String text, int offset) {
        if (text.isEmpty()) return null;
        NameAtOffset name = nameAt(text, offset);
        if (name == null) return null;

        QualifiedName qualified = qualifiedNameAt(text, name);
        if (qualified != null) {
            if (!qualified.isCallableSegment(name)) {
                if (!looksLikeVariableReference(text, name)) return null;
                return new SymbolAtOffset("", name.value(), name.start(), true);
            }
            String lookupName = qualified.lastSegment();
            if (!lookupName.isBlank()) return new SymbolAtOffset(qualified.owner(), lookupName, qualified.start(), false);
        }

        if (looksLikeCall(text, name.end())) {
            return new SymbolAtOffset("", name.value(), name.start(), false);
        }
        if (!looksLikeVariableReference(text, name)) return null;
        return new SymbolAtOffset("", name.value(), name.start(), true);
    }

    private static @Nullable NameAtOffset nameAt(String text, int offset) {
        int cursor = Math.max(0, Math.min(offset, text.length() - 1));
        if (!isJsNamePart(text.charAt(cursor)) && cursor > 0 && isJsNamePart(text.charAt(cursor - 1))) {
            cursor--;
        }
        if (!isJsNamePart(text.charAt(cursor))) return null;

        int start = cursor;
        while (start > 0 && isJsNamePart(text.charAt(start - 1))) start--;
        int end = cursor + 1;
        while (end < text.length() && isJsNamePart(text.charAt(end))) end++;
        return new NameAtOffset(text.substring(start, end), start, end);
    }

    private static @Nullable QualifiedName qualifiedNameAt(String text, NameAtOffset name) {
        int start = name.start();
        int end = name.end();

        while (true) {
            int dot = previousNonWhitespaceOffset(text, start);
            if (dot < 0 || text.charAt(dot) != '.') break;
            int segmentEnd = dot;
            int segmentStart = previousNameStart(text, segmentEnd);
            if (segmentStart < 0) break;
            start = segmentStart;
        }

        while (true) {
            int dot = nextNonWhitespaceOffset(text, end);
            if (dot < 0 || text.charAt(dot) != '.') break;
            int segmentStart = nextNonWhitespaceOffset(text, dot + 1);
            if (segmentStart < 0 || !isJsNamePart(text.charAt(segmentStart))) break;
            int segmentEnd = segmentStart + 1;
            while (segmentEnd < text.length() && isJsNamePart(text.charAt(segmentEnd))) segmentEnd++;
            end = segmentEnd;
        }

        if (start == name.start() && end == name.end()) return null;
        return new QualifiedName(text.substring(start, end), start, end);
    }

    private static boolean looksLikeCall(String text, int offset) {
        return nextNonWhitespace(text, offset) == '(';
    }

    private static boolean looksLikeVariableReference(String text, NameAtOffset name) {
        if (isJavaScriptKeyword(name.value())) return false;
        if (isDeclarationIdentifier(text, name)) return false;
        char next = nextNonWhitespace(text, name.end());
        return next != ':' && next != '{';
    }

    private static boolean isDeclarationIdentifier(String text, NameAtOffset name) {
        String previous = previousWord(text, name.start());
        return "var".equals(previous) || "let".equals(previous) || "const".equals(previous) || "function".equals(previous);
    }

    private static boolean isJavaScriptKeyword(String value) {
        switch (value) {
            case "break":
            case "case":
            case "catch":
            case "class":
            case "const":
            case "continue":
            case "debugger":
            case "default":
            case "delete":
            case "do":
            case "else":
            case "export":
            case "extends":
            case "finally":
            case "for":
            case "function":
            case "if":
            case "import":
            case "in":
            case "instanceof":
            case "let":
            case "new":
            case "return":
            case "super":
            case "switch":
            case "this":
            case "throw":
            case "try":
            case "typeof":
            case "var":
            case "void":
            case "while":
            case "with":
            case "yield":
            case "async":
            case "await":
            case "true":
            case "false":
            case "null":
            case "undefined":
                return true;
            default:
                return false;
        }
    }

    private static int declarationOffset(String text, String owner, String name, int sourceOffset, boolean includeVariables, long deadline) {
        if (timedOut(deadline) || !text.contains(name)) return -1;
        if (!owner.isBlank()) {
            int ownedOffset = ownedDeclarationOffset(text, owner, name, sourceOffset, deadline);
            return ownedOffset >= 0 ? ownedOffset : objectLiteralMethodOffset(text, owner, name, sourceOffset, deadline);
        }

        Matcher matcher = FUNCTION_DECLARATION.matcher(text);
        while (matcher.find()) {
            if (timedOut(deadline)) return -1;
            for (int group = 1; group <= matcher.groupCount(); group++) {
                String declared = matcher.group(group);
                if (!name.equals(declared) || isJavaScriptKeyword(name)) continue;
                int offset = matcher.start(group);
                if (offset != sourceOffset) return offset;
            }
        }
        if (includeVariables) {
            int variableOffset = variableDeclarationOffset(text, name, sourceOffset, deadline);
            if (variableOffset >= 0) return variableOffset;
            int parameterOffset = parameterDeclarationOffset(text, name, sourceOffset, deadline);
            if (parameterOffset >= 0) return parameterOffset;
            int jspVariableOffset = jspVariableDeclarationOffset(text, name, sourceOffset, deadline);
            if (jspVariableOffset >= 0) return jspVariableOffset;
        }
        return -1;
    }

    private static int variableDeclarationOffset(String text, String name, int sourceOffset, long deadline) {
        int bestBeforeSource = -1;
        int firstAfterSource = -1;
        Matcher matcher = VARIABLE_DECLARATION.matcher(text);
        while (matcher.find()) {
            if (timedOut(deadline)) return -1;
            int offset = variableNameOffsetInDeclaration(text, matcher.start(1), matcher.end(1), name);
            if (offset < 0 || offset == sourceOffset) continue;
            if (sourceOffset < 0) return offset;
            if (offset < sourceOffset) {
                bestBeforeSource = Math.max(bestBeforeSource, offset);
            } else if (firstAfterSource < 0) {
                firstAfterSource = offset;
            }
        }
        return bestBeforeSource >= 0 ? bestBeforeSource : firstAfterSource;
    }

    private static int parameterDeclarationOffset(String text, String name, int sourceOffset, long deadline) {
        int bestBeforeSource = -1;
        Matcher matcher = FUNCTION_PARAMETERS.matcher(text);
        while (matcher.find()) {
            if (timedOut(deadline)) return -1;
            int bodyStart = nextNonWhitespaceOffset(text, matcher.end());
            if (bodyStart < 0 || text.charAt(bodyStart) != '{') continue;
            int bodyEnd = matchingBraceOffset(text, bodyStart, deadline);
            if (sourceOffset >= 0 && bodyEnd >= 0 && (sourceOffset < bodyStart || sourceOffset > bodyEnd)) continue;

            int offset = parameterNameOffset(text, matcher.start(1), matcher.end(1), name);
            if (offset < 0 || offset == sourceOffset) continue;
            if (sourceOffset < 0) return offset;
            if (offset < sourceOffset) bestBeforeSource = Math.max(bestBeforeSource, offset);
        }
        return bestBeforeSource;
    }

    private static int jspVariableDeclarationOffset(String text, String name, int sourceOffset, long deadline) {
        int bestBeforeSource = -1;
        int firstAfterSource = -1;
        Matcher matcher = JSP_VAR_ATTRIBUTE.matcher(text);
        while (matcher.find()) {
            if (timedOut(deadline)) return -1;
            if (!name.equals(matcher.group(2)) || !isInsideTag(text, matcher.start())) continue;
            int offset = matcher.start(2);
            if (offset == sourceOffset) continue;
            if (sourceOffset < 0) return offset;
            if (offset < sourceOffset) {
                bestBeforeSource = Math.max(bestBeforeSource, offset);
            } else if (firstAfterSource < 0) {
                firstAfterSource = offset;
            }
        }
        return bestBeforeSource >= 0 ? bestBeforeSource : firstAfterSource;
    }

    private static boolean isInsideTag(String text, int offset) {
        int open = text.lastIndexOf('<', offset);
        int close = text.lastIndexOf('>', offset);
        return open >= 0 && open > close;
    }

    private static int parameterNameOffset(String text, int start, int end, String name) {
        int cursor = start;
        while (cursor < end) {
            cursor = nextDeclarationNameOffset(text, cursor, end);
            if (cursor < 0) return -1;
            int nameEnd = cursor + 1;
            while (nameEnd < end && isJsNamePart(text.charAt(nameEnd))) nameEnd++;
            if (name.equals(text.substring(cursor, nameEnd))) return cursor;
            cursor = nameEnd;
            while (cursor < end && text.charAt(cursor) != ',') cursor++;
            if (cursor < end) cursor++;
        }
        return -1;
    }

    private static int matchingBraceOffset(String text, int openBrace, long deadline) {
        int depth = 0;
        for (int i = openBrace; i < text.length(); i++) {
            if ((i & 1023) == 0 && timedOut(deadline)) return -1;
            i = skipStringOrComment(text, i, text.length());
            if (i >= text.length()) return -1;
            char c = text.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    /** i가 문자열이나 주석의 시작이면 그 뒤의 첫 위치를, 아니면 i를 돌려준다. */
    private static int skipStringOrComment(String text, int i, int end) {
        return skipStringOrComment(text, i, end, false);
    }

    private static int skipStringOrComment(String text, int i, int end, boolean single) {
        int start = i;
        while (i < end && !(single && i > start)) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'' || c == '`') {
                i++;
                while (i < end && text.charAt(i) != c) {
                    // 따옴표가 닫히지 않은 줄(정규식 리터럴 등)이 뒤쪽 전체를 삼키지 않게 줄 끝에서 멈춘다.
                    if (c != '`' && text.charAt(i) == '\n') break;
                    i += text.charAt(i) == '\\' ? 2 : 1;
                }
                i++;
            } else if (c == '/' && JspLiteLexer.regexEnd(text, i, end) >= 0) {
                i = JspLiteLexer.regexEnd(text, i, end);
            } else if (text.startsWith("//", i)) {
                int lineEnd = text.indexOf('\n', i);
                i = lineEnd < 0 ? end : lineEnd;
            } else if (text.startsWith("/*", i)) {
                int close = text.indexOf("*/", i + 2);
                i = close < 0 ? end : close + 2;
            } else {
                return i;
            }
        }
        return Math.min(i, end);
    }

    private static int variableNameOffsetInDeclaration(String text, int start, int end, String name) {
        int cursor = start;
        while (cursor < end) {
            cursor = nextDeclarationNameOffset(text, cursor, end);
            if (cursor < 0) return -1;
            int nameEnd = cursor + 1;
            while (nameEnd < end && isJsNamePart(text.charAt(nameEnd))) nameEnd++;
            if (name.equals(text.substring(cursor, nameEnd))) return cursor;
            cursor = skipInitializer(text, nameEnd, end);
            if (cursor < end && text.charAt(cursor) == ',') cursor++;
        }
        return -1;
    }

    private static int nextDeclarationNameOffset(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || c == ',') continue;
            return isJsNameStart(c) ? i : -1;
        }
        return -1;
    }

    private static int skipInitializer(String text, int start, int end) {
        int i = start;
        while (i < end && Character.isWhitespace(text.charAt(i))) i++;
        if (i >= end || text.charAt(i) != '=') return i;
        int paren = 0;
        int bracket = 0;
        int brace = 0;
        for (i++; i < end; i++) {
            i = skipStringOrComment(text, i, end);
            if (i >= end) return end;
            char c = text.charAt(i);
            if (c == '(') {
                paren++;
            } else if (c == ')' && paren > 0) {
                paren--;
            } else if (c == '[') {
                bracket++;
            } else if (c == ']' && bracket > 0) {
                bracket--;
            } else if (c == '{') {
                brace++;
            } else if (c == '}' && brace > 0) {
                brace--;
            } else if (c == ',' && paren == 0 && bracket == 0 && brace == 0) {
                return i;
            }
        }
        return i;
    }

    private static int ownedDeclarationOffset(String text, String owner, String name, int sourceOffset, long deadline) {
        Pattern owned = Pattern.compile("\\b" + Pattern.quote(owner) + "\\s*\\.\\s*" + Pattern.quote(name)
                + "\\s*=\\s*(?:function\\b|(?:async\\s*)?\\([^;{}]*\\)\\s*=>|(?:async\\s*)?[A-Za-z_$][A-Za-z0-9_$]*\\s*=>)");
        Matcher matcher = owned.matcher(text);
        while (matcher.find()) {
            if (timedOut(deadline)) return -1;
            int nameAt = text.indexOf(name, matcher.start());
            if (nameAt >= 0 && nameAt <= matcher.end() && nameAt != sourceOffset) return nameAt;
        }
        return -1;
    }

    /** var form = { submit: function() {} } 처럼 객체 리터럴 바로 아래에 선언된 메서드. */
    private static int objectLiteralMethodOffset(String text, String owner, String name, int sourceOffset, long deadline) {
        String object = owner.substring(owner.lastIndexOf('.') + 1).strip();
        Pattern literal = Pattern.compile("(?<![A-Za-z0-9_$])" + Pattern.quote(object) + "['\"]?\\s*[=:]\\s*\\{");
        Matcher matcher = literal.matcher(text);
        while (matcher.find()) {
            if (timedOut(deadline)) return -1;
            int offset = directMethodOffset(text, matcher.end() - 1, name, deadline);
            if (offset >= 0 && offset != sourceOffset) return offset;
        }
        return -1;
    }

    static int directMethodOffset(String text, int openBrace, String name, long deadline) {
        int depth = 0;
        for (int i = openBrace; i < text.length(); i++) {
            if ((i & 1023) == 0 && timedOut(deadline)) return -1;
            // 'submit': function() {} 처럼 따옴표로 감싼 키
            char quote = text.charAt(i);
            if (depth == 1 && (quote == '"' || quote == '\'') && text.startsWith(name + quote, i + 1)
                    && METHOD_VALUE.matcher(text).region(i + name.length() + 2, text.length()).lookingAt()) {
                return i + 1;
            }
            i = skipStringOrComment(text, i, text.length());
            if (i >= text.length()) return -1;
            char c = text.charAt(i);
            if (c == '{' || c == '(' || c == '[') {
                depth++;
            } else if (c == '}' || c == ')' || c == ']') {
                depth--;
                if (depth == 0) return -1;
            } else if (isJsNameStart(c)) {
                int end = i + 1;
                while (end < text.length() && isJsNamePart(text.charAt(end))) end++;
                if (depth == 1 && end - i == name.length() && text.startsWith(name, i)
                        && METHOD_VALUE.matcher(text).region(end, text.length()).lookingAt()) {
                    return i;
                }
                i = end - 1;
            }
        }
        return -1;
    }

    private static @Nullable PsiElement externalDeclaration(PsiFile jspFile, SymbolAtOffset symbol, boolean searchScripts, long deadline) {
        Set<VirtualFile> visited = new LinkedHashSet<>(JspLiteProjectFiles.includedFiles(jspFile));
        if (searchScripts) visited.addAll(JspLiteProjectFiles.linkedScripts(jspFile));
        ExternalSearch search = new ExternalSearch(jspFile, symbol, deadline);
        for (VirtualFile linked : visited) {
            PsiElement target = search.declarationIn(linked);
            if (target != null) return target;
        }
        if (searchScripts && !DumbService.isDumb(jspFile.getProject())) {
            for (VirtualFile script : indexedJavaScriptFiles(jspFile.getProject())) {
                if (timedOut(deadline)) break;
                if (visited.contains(script)) continue;
                PsiElement target = search.declarationIn(script);
                if (target != null) return target;
            }
        }
        return search.fallback;
    }

    private static final class ExternalSearch {
        private final PsiFile context;
        private final SymbolAtOffset symbol;
        private final long deadline;
        /**
         * 주석을 지운 텍스트에서는 못 찾았지만 원문에는 있는 첫 선언.
         * 주석 판별이 틀렸거나 압축 파일에만 있는 함수라도 이동은 되도록, 다른 곳에 없을 때만 쓴다.
         */
        private @Nullable PsiElement fallback;

        private ExternalSearch(PsiFile context, SymbolAtOffset symbol, long deadline) {
            this.context = context;
            this.symbol = symbol;
            this.deadline = deadline;
        }

        private @Nullable PsiElement declarationIn(VirtualFile file) {
            if (timedOut(deadline)) return null;
            // PSI를 만들지 않고 텍스트만 읽어서 후보가 아닌 파일을 빠르게 거른다.
            String text = JspLiteProjectFiles.textOf(file);
            String owner = symbol.owner();
            String name = symbol.lookupName();
            if (!text.contains(name)) return null;
            if (!owner.isBlank() && !text.contains(owner.substring(owner.lastIndexOf('.') + 1).strip())) return null;
            // 압축 라이브러리는 이동 대상으로 의미가 적어 뒤로 미룬다.
            if (!file.getName().endsWith(".min.js")) {
                String code = file.getName().endsWith(".js") ? withoutScriptComments(text) : JspLiteStructure.of(text).textWithoutComments();
                PsiElement target = element(file, declarationOffset(code, owner, name, -1, true, deadline));
                if (target != null) return target;
            }
            if (fallback == null && !symbol.includeVariables()) {
                fallback = element(file, declarationOffset(text, owner, name, -1, false, deadline));
            }
            return null;
        }

        private @Nullable PsiElement element(VirtualFile file, int offset) {
            PsiFile target = offset < 0 ? null : PsiManager.getInstance(context.getProject()).findFile(file);
            return target == null ? null : new OffsetNavigationElement(target, offset, symbol.lookupName());
        }
    }

    /** 위치는 그대로 두고 JS 주석을 공백으로 바꾼다. */
    private static String withoutScriptComments(String text) {
        StringBuilder result = new StringBuilder(text);
        int i = 0;
        while (i < text.length()) {
            int next = skipStringOrComment(text, i, text.length(), true);
            if (next == i) {
                i++;
                continue;
            }
            if (text.startsWith("//", i) || text.startsWith("/*", i)) {
                for (int j = i; j < next; j++) {
                    if (text.charAt(j) != '\n' && text.charAt(j) != '\r') result.setCharAt(j, ' ');
                }
            }
            i = next;
        }
        return result.toString();
    }

    private static Collection<VirtualFile> indexedJavaScriptFiles(Project project) {
        return FilenameIndex.getAllFilesByExt(project, "js", GlobalSearchScope.projectScope(project));
    }

    /** 사용자가 입력을 시작하면 IDE가 검색을 취소할 수 있도록 취소 여부도 함께 확인한다. */
    static boolean timedOut(long deadline) {
        ProgressManager.checkCanceled();
        return System.nanoTime() >= deadline;
    }

    private static char nextNonWhitespace(String text, int offset) {
        int found = nextNonWhitespaceOffset(text, offset);
        return found < 0 ? '\0' : text.charAt(found);
    }

    private static int nextNonWhitespaceOffset(String text, int offset) {
        for (int i = offset; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c)) return i;
        }
        return -1;
    }

    private static int previousNonWhitespaceOffset(String text, int offset) {
        for (int i = offset - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c)) return i;
        }
        return -1;
    }

    private static int previousNameStart(String text, int offset) {
        int end = offset;
        while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) end--;
        if (end <= 0 || !isJsNamePart(text.charAt(end - 1))) return -1;
        int start = end - 1;
        while (start > 0 && isJsNamePart(text.charAt(start - 1))) start--;
        return start;
    }

    private static String previousWord(String text, int offset) {
        int i = offset - 1;
        while (i >= 0 && Character.isWhitespace(text.charAt(i))) i--;
        while (i >= 0 && !isJsNamePart(text.charAt(i))) i--;
        if (i < 0) return "";
        int end = i + 1;
        while (i >= 0 && isJsNamePart(text.charAt(i))) i--;
        return text.substring(i + 1, end);
    }

    private static boolean isJsNameStart(char c) {
        return Character.isLetter(c) || c == '_' || c == '$';
    }

    private static boolean isJsNamePart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static final class NameAtOffset {
        private final String value;
        private final int start;
        private final int end;

        private NameAtOffset(String value, int start, int end) {
            this.value = value;
            this.start = start;
            this.end = end;
        }

        private String value() {
            return value;
        }

        private int start() {
            return start;
        }

        private int end() {
            return end;
        }
    }

    private static final class SymbolAtOffset {
        private final String owner;
        private final String lookupName;
        private final int start;
        private final boolean includeVariables;

        private SymbolAtOffset(String owner, String lookupName, int start, boolean includeVariables) {
            this.owner = owner;
            this.lookupName = lookupName;
            this.start = start;
            this.includeVariables = includeVariables;
        }

        private String owner() {
            return owner;
        }

        private String lookupName() {
            return lookupName;
        }

        private int start() {
            return start;
        }

        private boolean includeVariables() {
            return includeVariables;
        }
    }

    private static final class QualifiedName {
        private final String value;
        private final int start;
        private final int end;

        private QualifiedName(String value, int start, int end) {
            this.value = value;
            this.start = start;
            this.end = end;
        }

        private int start() {
            return start;
        }

        private boolean isCallableSegment(NameAtOffset name) {
            int dot = value.lastIndexOf('.');
            int lastSegmentStart = dot < 0 ? start : start + dot + 1;
            return name.start() >= lastSegmentStart;
        }

        private String owner() {
            int dot = value.lastIndexOf('.');
            return dot < 0 ? "" : value.substring(0, dot).strip();
        }

        private String lastSegment() {
            int dot = value.lastIndexOf('.');
            return dot < 0 ? value : value.substring(dot + 1);
        }
    }

    private static final class OffsetNavigationElement extends FakePsiElement {
        private final PsiFile file;
        private final int offset;
        private final String name;
        private final String presentableText;
        private final String location;

        private OffsetNavigationElement(PsiFile file, int offset, String name) {
            this(file, offset, name, name, file.getName());
        }

        private OffsetNavigationElement(PsiFile file, int offset, String name, String presentableText, String location) {
            this.file = file;
            this.offset = offset;
            this.name = name;
            this.presentableText = presentableText;
            this.location = location;
        }

        @Override
        public String getPresentableText() {
            return presentableText.length() > MAX_PRESENTABLE_LENGTH ? presentableText.substring(0, MAX_PRESENTABLE_LENGTH) + "..." : presentableText;
        }

        @Override
        public String getLocationString() {
            return location;
        }

        @Override
        public PsiElement getParent() {
            return file;
        }

        @Override
        public PsiFile getContainingFile() {
            return file;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public void navigate(boolean requestFocus) {
            VirtualFile virtualFile = file.getVirtualFile();
            if (virtualFile != null) {
                JspLiteNavigation.navigate(file.getProject(), virtualFile, offset, requestFocus);
            }
        }

        @Override
        public boolean canNavigate() {
            return file.getVirtualFile() != null;
        }

        @Override
        public boolean canNavigateToSource() {
            return canNavigate();
        }
    }
}
