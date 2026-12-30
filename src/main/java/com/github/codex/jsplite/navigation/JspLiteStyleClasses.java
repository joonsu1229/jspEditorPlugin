package com.github.codex.jsplite.navigation;

import com.github.codex.jsplite.navigation.JspLiteUsages.Usage;
import com.github.codex.jsplite.project.JspLiteProjectFiles;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** class="..." 안의 이름을 style 블록, 연결된 CSS, 프로젝트 CSS 순서로 찾는다. */
final class JspLiteStyleClasses {
    private static final int MAX_TARGETS = 50;
    private static final int ATTRIBUTE_LIMIT = 500;
    private static final Pattern CLASS_ATTRIBUTE = Pattern.compile("\\s(?:class|styleClass|cssClass)\\s*=\\s*([\"'])((?:(?!\\1)[^<>])*)$");
    private static final Pattern STYLE_BLOCK = Pattern.compile("<style\\b[^>]*>(.*?)</style", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private JspLiteStyleClasses() {
    }

    static @NotNull List<Usage> find(@NotNull PsiFile file, @NotNull String text, int offset, long deadline) {
        int start = offset;
        while (start > 0 && isNamePart(text.charAt(start - 1))) start--;
        int end = offset;
        while (end < text.length() && isNamePart(text.charAt(end))) end++;
        VirtualFile current = JspLiteProjectFiles.virtualFile(file);
        if (start == end || current == null) return List.of();
        String before = text.substring(Math.max(0, start - ATTRIBUTE_LIMIT), start);
        if (!CLASS_ATTRIBUTE.matcher(before).find()) return List.of();

        Pattern selector = Pattern.compile("\\." + Pattern.quote(text.substring(start, end)) + "(?![\\w-])");
        List<Usage> result = new ArrayList<>();
        Matcher block = STYLE_BLOCK.matcher(text);
        while (block.find()) collect(current, text, block.start(1), block.end(1), selector, result);
        Set<VirtualFile> linked = JspLiteProjectFiles.linkedStyles(file);
        for (VirtualFile style : linked) collect(style, selector, deadline, result);
        if (!result.isEmpty() || DumbService.isDumb(file.getProject())) return result;

        for (VirtualFile style : FilenameIndex.getAllFilesByExt(file.getProject(), "css", GlobalSearchScope.projectScope(file.getProject()))) {
            if (!linked.contains(style) && !style.getName().endsWith(".min.css")) collect(style, selector, deadline, result);
        }
        return result;
    }

    private static void collect(VirtualFile file, Pattern selector, long deadline, List<Usage> result) {
        if (JspLiteGotoDeclarationHandler.timedOut(deadline)) return;
        String text = JspLiteProjectFiles.textOf(file);
        collect(file, text, 0, text.length(), selector, result);
    }

    private static void collect(VirtualFile file, String text, int from, int to, Pattern selector, List<Usage> result) {
        Matcher matcher = selector.matcher(text).region(from, to);
        while (matcher.find() && result.size() < MAX_TARGETS) {
            if (isSelector(text, matcher.end(), to)) result.add(new Usage(file, text, matcher.start() + 1));
        }
    }

    /** 뒤에 '{'가 먼저 나와야 선택자다. url(a.png)이나 주석 속 이름을 거른다. */
    private static boolean isSelector(String text, int offset, int to) {
        for (int i = offset; i < to; i++) {
            char c = text.charAt(i);
            if (c == '{') return true;
            if (c == '}' || c == ';' || c == '*' && i + 1 < to && text.charAt(i + 1) == '/') return false;
        }
        return false;
    }

    private static boolean isNamePart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-';
    }
}
