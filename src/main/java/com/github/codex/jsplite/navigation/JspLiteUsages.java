package com.github.codex.jsplite.navigation;

import com.github.codex.jsplite.lexer.JspLiteLexer;
import com.github.codex.jsplite.lexer.JspLiteTokenTypes;
import com.github.codex.jsplite.project.JspLiteProjectFiles;
import com.github.codex.jsplite.structure.JspLiteStructure.Function;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 함수를 호출하는 곳을 찾는다. save()처럼 같은 이름이 화면마다 있으므로 프로젝트 전체가 아니라
 * 그 함수가 실제로 보이는 범위(include 관계의 JSP와 거기 연결된 JS)만 본다.
 */
final class JspLiteUsages {
    private static final int MAX_USAGES = 200;
    private static final Set<String> SELF = Set.of("this", "self", "that", "_this");
    /** 어떤 객체에서든 호출될 수 있는 선언. */
    private static final Set<String> ANY_OWNER = Set.of("fn", "prototype");
    private static final Pattern OBJECT = Pattern.compile("([A-Za-z_$][A-Za-z0-9_$]*)['\"]?\\s*[=:]\\s*\\{");

    private final String name;
    private final boolean java;
    /** null이면 전역 함수. */
    private final String owner;
    private final Pattern callInString;
    private final List<Usage> result = new ArrayList<>();

    private JspLiteUsages(String name, boolean java, @Nullable String owner) {
        this.name = name;
        this.java = java;
        this.owner = owner;
        String qualifier = owner == null ? "(?<![A-Za-z0-9_$.])(?:window\\.)?"
                : ANY_OWNER.contains(owner) ? "\\." : "(?<![A-Za-z0-9_$])" + Pattern.quote(owner) + "\\s*\\.\\s*";
        callInString = Pattern.compile(qualifier + "(" + Pattern.quote(name) + ")\\s*\\(");
    }

    static final class Usage {
        private final VirtualFile file;
        private final int offset;
        private final int line;
        private final String lineText;

        private Usage(VirtualFile file, String text, int offset) {
            this.file = file;
            this.offset = offset;
            int start = text.lastIndexOf('\n', offset - 1) + 1;
            int end = text.indexOf('\n', offset);
            this.lineText = text.substring(start, end < 0 ? text.length() : end).trim();
            int count = 1;
            for (int i = 0; i < start; i++) if (text.charAt(i) == '\n') count++;
            this.line = count;
        }

        VirtualFile file() {
            return file;
        }

        int offset() {
            return offset;
        }

        int line() {
            return line;
        }

        String lineText() {
            return lineText;
        }
    }

    static @NotNull List<Usage> find(@NotNull PsiFile file, @NotNull String text, @NotNull Function function, long deadline) {
        VirtualFile current = JspLiteProjectFiles.virtualFile(file);
        if (current == null) return List.of();
        String owner = null;
        if (!function.java()) {
            int before = previousNonWhitespace(text, function.nameOffset());
            if (before >= 0 && text.charAt(before) == '.') {
                owner = wordBefore(text, before);
                if ("window".equals(owner)) owner = null;
            } else if (isObjectKey(text, function)) {
                owner = objectName(text, function, deadline);
                // $.ajax({ success: function() {} }) 처럼 이름 없는 객체의 콜백은 직접 호출되지 않는다.
                if (owner == null) return List.of();
            }
        }

        JspLiteUsages usages = new JspLiteUsages(function.name(), function.java(), owner);
        usages.collect(current, file.getText(), function.nameOffset(), deadline);
        Set<VirtualFile> related = new LinkedHashSet<>(JspLiteProjectFiles.relatedFiles(file, !function.java()));
        related.remove(current);
        for (VirtualFile other : related) {
            if (JspLiteGotoDeclarationHandler.timedOut(deadline) || usages.result.size() >= MAX_USAGES) break;
            if (other.getName().endsWith(".min.js")) continue;
            String otherText = JspLiteProjectFiles.textOf(other);
            if (otherText.contains(function.name())) usages.collect(other, otherText, -1, deadline);
        }
        return usages.result;
    }

    private void collect(VirtualFile file, String text, int declaration, long deadline) {
        JspLiteLexer lexer = new JspLiteLexer();
        lexer.start(text, 0, text.length(), file.getName().endsWith(".js") ? JspLiteLexer.SCRIPT : 0);
        boolean el = false;
        int count = 0;
        for (; lexer.getTokenType() != null && result.size() < MAX_USAGES; lexer.advance()) {
            if ((++count & 1023) == 0 && JspLiteGotoDeclarationHandler.timedOut(deadline)) return;
            IElementType type = lexer.getTokenType();
            int start = lexer.getTokenStart();
            int end = lexer.getTokenEnd();
            if (type == JspLiteTokenTypes.EL_EXPRESSION) {
                el = end - start == 2;
            } else if (!el && (type == JspLiteTokenTypes.STRING || type == JspLiteTokenTypes.HTML_STRING)) {
                if (!java && end - start > name.length()) collectInString(file, text, start, end, type == JspLiteTokenTypes.HTML_STRING);
            } else if (!el && end - start == name.length() && start != declaration && isIdentifier(type) && text.startsWith(name, start)
                    && java == (lexer.getContext() == JspLiteLexer.Context.JAVA) && isUsage(text, start, end, declaration >= 0)) {
                result.add(new Usage(file, text, start));
            }
        }
    }

    /** onclick="save()" 또는 '<a onclick="save()">' 처럼 문자열 안에 있는 호출. */
    private void collectInString(VirtualFile file, String text, int start, int end, boolean attribute) {
        Matcher matcher = callInString.matcher(text).region(start, Math.min(text.length(), end));
        matcher.useTransparentBounds(true);
        while (matcher.find()) {
            if (attribute && !JspLiteGotoDeclarationHandler.isScriptAttribute(text, matcher.start(1))) continue;
            result.add(new Usage(file, text, matcher.start(1)));
        }
    }

    private boolean isUsage(String text, int start, int end, boolean sameFile) {
        int before = previousNonWhitespace(text, start);
        if (before >= 0 && text.charAt(before) == '.') {
            String qualifier = wordBefore(text, before);
            if (owner == null) return "window".equals(qualifier) && !isDeclaration(text, start, end);
            boolean matches = owner.equals(qualifier) || ANY_OWNER.contains(owner) || sameFile && SELF.contains(qualifier);
            return matches && !isDeclaration(text, start, end);
        }
        return owner == null && !isDeclaration(text, start, end);
    }

    private static boolean isDeclaration(String text, int start, int end) {
        String previous = wordBefore(text, start);
        int before = previousNonWhitespace(text, start);
        if (before >= 0 && Character.isJavaIdentifierPart(text.charAt(before))
                && Set.of("function", "var", "let", "const").contains(previous)) return true;
        int next = nextNonWhitespace(text, end);
        if (next < 0) return false;
        char c = text.charAt(next);
        if (c == ':') return true;
        if (c == '=') return next + 1 >= text.length() || text.charAt(next + 1) != '=';
        if (c != '(') return false;
        int depth = 0;
        for (int i = next; i < text.length() && i < next + 500; i++) {
            if (text.charAt(i) == '(') depth++;
            if (text.charAt(i) == ')' && --depth == 0) {
                int body = nextNonWhitespace(text, i + 1);
                return body >= 0 && text.charAt(body) == '{';
            }
        }
        return false;
    }

    private static boolean isObjectKey(String text, Function function) {
        int next = nextNonWhitespace(text, function.nameOffset() + function.name().length());
        if (next >= 0 && (text.charAt(next) == '"' || text.charAt(next) == '\'')) next = nextNonWhitespace(text, next + 1);
        if (next >= 0 && text.charAt(next) == ':') return true;
        if (next < 0 || text.charAt(next) != '(') return false;
        return !"function".equals(wordBefore(text, function.nameOffset()));
    }

    private static @Nullable String objectName(String text, Function function, long deadline) {
        Matcher matcher = OBJECT.matcher(text);
        while (matcher.find() && matcher.start() < function.nameOffset()) {
            if (JspLiteGotoDeclarationHandler.timedOut(deadline)) return null;
            if (JspLiteGotoDeclarationHandler.directMethodOffset(text, matcher.end() - 1, function.name(), deadline) == function.nameOffset()) {
                return matcher.group(1);
            }
        }
        return null;
    }

    private static boolean isIdentifier(IElementType type) {
        return type == JspLiteTokenTypes.FUNCTION || type == JspLiteTokenTypes.VARIABLE || type == JspLiteTokenTypes.PROPERTY
                || type == JspLiteTokenTypes.PARAMETER;
    }

    private static String wordBefore(String text, int offset) {
        int end = previousNonWhitespace(text, offset) + 1;
        int start = end;
        while (start > 0 && Character.isJavaIdentifierPart(text.charAt(start - 1))) start--;
        return text.substring(start, end);
    }

    private static int previousNonWhitespace(String text, int offset) {
        int i = offset - 1;
        while (i >= 0 && Character.isWhitespace(text.charAt(i))) i--;
        return i;
    }

    private static int nextNonWhitespace(String text, int offset) {
        for (int i = offset; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) return i;
        }
        return -1;
    }
}
