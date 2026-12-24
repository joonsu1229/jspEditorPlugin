package com.github.codex.jsplite.editor;

import com.github.codex.jsplite.lexer.JspLiteLexer;
import com.github.codex.jsplite.lexer.JspLiteLexer.Context;
import com.intellij.codeInsight.generation.CommenterDataHolder;
import com.intellij.codeInsight.generation.SelfManagingCommenter;
import com.intellij.codeInsight.generation.SelfManagingCommenterUtil;
import com.intellij.lang.Commenter;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Pattern;

public final class JspLiteCommenter implements Commenter, SelfManagingCommenter<JspLiteCommenter.CommentingState> {
    private static final String CODE_LINE_PREFIX = "//";
    private static final String CODE_BLOCK_PREFIX = "/*";
    private static final String CODE_BLOCK_SUFFIX = "*/";
    private static final String HTML_BLOCK_PREFIX = "<!--";
    private static final String HTML_BLOCK_SUFFIX = "-->";
    private static final String JSP_BLOCK_PREFIX = "<%--";
    private static final String JSP_BLOCK_SUFFIX = "--%>";
    private static final Pattern JSP_CODE = Pattern.compile("<%|[$#]\\{|</?[A-Za-z_]\\w*:[A-Za-z_]");
    private static final Pattern JSP_TAG_START = Pattern.compile("^(?:<%|</?[A-Za-z_]\\w*:[A-Za-z_])");

    @Override
    public @Nullable String getLineCommentPrefix() {
        return CODE_LINE_PREFIX;
    }

    @Override
    public @Nullable String getBlockCommentPrefix() {
        return HTML_BLOCK_PREFIX;
    }

    @Override
    public @Nullable String getBlockCommentSuffix() {
        return HTML_BLOCK_SUFFIX;
    }

    @Override
    public @Nullable String getCommentedBlockCommentPrefix() {
        return JSP_BLOCK_PREFIX;
    }

    @Override
    public @Nullable String getCommentedBlockCommentSuffix() {
        return JSP_BLOCK_SUFFIX;
    }

    @Override
    public CommentingState createLineCommentingState(int startLine, int endLine, Document document, PsiFile file) {
        int[] offsets = new int[endLine - startLine + 1];
        for (int i = 0; i < offsets.length; i++) offsets[i] = document.getLineStartOffset(startLine + i);
        Context[] contexts = contextsAt(document.getCharsSequence(), offsets);
        Style[] styles = new Style[offsets.length];
        for (int i = 0; i < styles.length; i++) {
            String line = document.getText(TextRange.create(offsets[i], document.getLineEndOffset(startLine + i)));
            styles[i] = lineStyle(contexts[i], line.trim());
        }
        return new CommentingState(startLine, styles);
    }

    @Override
    public CommentingState createBlockCommentingState(int selectionStart, int selectionEnd, Document document, PsiFile file) {
        String selection = document.getText(TextRange.create(selectionStart, Math.max(selectionStart, selectionEnd))).trim();
        Context context = contextsAt(document.getCharsSequence(), selectionStart)[0];
        return new CommentingState(0, new Style[]{context == Context.HTML ? markupStyle(selection) : Style.CODE_BLOCK});
    }

    @Override
    public void commentLine(int line, int offset, Document document, CommentingState state) {
        Style style = state.at(line);
        if (!style.suffix.isEmpty()) document.insertString(document.getLineEndOffset(line), style.suffix);
        document.insertString(offset, style.prefix);
    }

    @Override
    public void uncommentLine(int line, int offset, Document document, CommentingState state) {
        if (!isLineCommented(line, offset, document, state)) return;
        Style style = state.at(line);
        int lineEnd = document.getLineEndOffset(line);
        int suffixStart = trimmedEnd(document, offset, lineEnd) - style.suffix.length();
        document.deleteString(suffixStart, suffixStart + style.suffix.length());
        document.deleteString(offset, offset + style.prefix.length());
    }

    @Override
    public boolean isLineCommented(int line, int offset, Document document, CommentingState state) {
        int lineEnd = document.getLineEndOffset(line);
        return offset <= lineEnd && state.at(line).wraps(document.getText(TextRange.create(offset, lineEnd)).trim());
    }

    @Override
    public String getCommentPrefix(int line, Document document, CommentingState state) {
        return state.at(line).prefix;
    }

    @Override
    public TextRange getBlockCommentRange(int selectionStart, int selectionEnd, Document document, CommentingState state) {
        Style style = state.at(0);
        return SelfManagingCommenterUtil.getBlockCommentRange(selectionStart, selectionEnd, document, style.prefix, style.suffix);
    }

    @Override
    public String getBlockCommentPrefix(int selectionStart, Document document, CommentingState state) {
        return state.at(0).prefix;
    }

    @Override
    public String getBlockCommentSuffix(int selectionEnd, Document document, CommentingState state) {
        return state.at(0).suffix;
    }

    @Override
    public void uncommentBlockComment(int startOffset, int endOffset, Document document, CommentingState state) {
        Style style = state.at(0);
        SelfManagingCommenterUtil.uncommentBlockComment(startOffset, endOffset, document, style.prefix, style.suffix);
    }

    @Override
    public TextRange insertBlockComment(int startOffset, int endOffset, Document document, CommentingState state) {
        Style style = state.at(0);
        return SelfManagingCommenterUtil.insertBlockComment(startOffset, endOffset, document, style.prefix, style.suffix);
    }

    private static Style lineStyle(Context context, String line) {
        if (context == Context.HTML) return markupStyle(line);
        if (context == Context.JAVA) return Style.CODE_LINE;
        // JS나 CSS 주석 안의 JSP 태그는 서버에서 그대로 실행되므로 JSP 주석을 쓴다.
        if (Style.JSP.wraps(line) || JSP_TAG_START.matcher(line).find() && !line.contains(JSP_BLOCK_PREFIX)) return Style.JSP;
        return context == Context.SCRIPT ? Style.CODE_LINE : Style.CODE_BLOCK;
    }

    /** HTML 주석은 안에 있는 JSP 코드의 실행을 막지 못하고 결과도 브라우저로 보내므로, JSP 코드가 있으면 JSP 주석을 쓴다. */
    private static Style markupStyle(String text) {
        if (Style.JSP.wraps(text)) return Style.JSP;
        if (Style.HTML.wraps(text)) return Style.HTML;
        // JSP 주석은 중첩할 수 없다.
        return JSP_CODE.matcher(text).find() && !text.contains(JSP_BLOCK_PREFIX) ? Style.JSP : Style.HTML;
    }

    private static int trimmedEnd(Document document, int start, int end) {
        CharSequence text = document.getCharsSequence();
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) end--;
        return end;
    }

    /** 오름차순으로 정렬된 위치들의 언어를 렉서로 한 번에 구한다. */
    private static Context[] contextsAt(CharSequence text, int... offsets) {
        Context[] contexts = new Context[offsets.length];
        JspLiteLexer lexer = new JspLiteLexer();
        lexer.start(text, 0, text.length(), 0);
        Context current = Context.HTML;
        for (int i = 0; i < offsets.length; i++) {
            while (lexer.getTokenType() != null && lexer.getTokenStart() < offsets[i]) {
                current = lexer.getContext();
                lexer.advance();
            }
            contexts[i] = current;
        }
        return contexts;
    }

    private enum Style {
        CODE_LINE(CODE_LINE_PREFIX, ""),
        CODE_BLOCK(CODE_BLOCK_PREFIX, CODE_BLOCK_SUFFIX),
        HTML(HTML_BLOCK_PREFIX, HTML_BLOCK_SUFFIX),
        JSP(JSP_BLOCK_PREFIX, JSP_BLOCK_SUFFIX);

        private final String prefix;
        private final String suffix;

        Style(String prefix, String suffix) {
            this.prefix = prefix;
            this.suffix = suffix;
        }

        private boolean wraps(String text) {
            return text.length() >= prefix.length() + suffix.length() && text.startsWith(prefix) && text.endsWith(suffix);
        }
    }

    public static final class CommentingState extends CommenterDataHolder {
        private final int startLine;
        private final Style[] styles;

        private CommentingState(int startLine, Style[] styles) {
            this.startLine = startLine;
            this.styles = styles;
        }

        private Style at(int line) {
            return styles[Math.max(0, Math.min(line - startLine, styles.length - 1))];
        }
    }
}
