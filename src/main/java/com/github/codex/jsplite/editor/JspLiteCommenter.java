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

public final class JspLiteCommenter implements Commenter, SelfManagingCommenter<JspLiteCommenter.CommentingState> {
    private static final String CODE_LINE_PREFIX = "//";
    private static final String CODE_BLOCK_PREFIX = "/*";
    private static final String CODE_BLOCK_SUFFIX = "*/";
    private static final String HTML_BLOCK_PREFIX = "<!--";
    private static final String HTML_BLOCK_SUFFIX = "-->";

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
        return "<%--";
    }

    @Override
    public @Nullable String getCommentedBlockCommentSuffix() {
        return "--%>";
    }

    @Override
    public CommentingState createLineCommentingState(int startLine, int endLine, Document document, PsiFile file) {
        int[] offsets = new int[endLine - startLine + 1];
        for (int i = 0; i < offsets.length; i++) offsets[i] = document.getLineStartOffset(startLine + i);
        return new CommentingState(startLine, contextsAt(document.getCharsSequence(), offsets));
    }

    @Override
    public CommentingState createBlockCommentingState(int selectionStart, int selectionEnd, Document document, PsiFile file) {
        return new CommentingState(0, contextsAt(document.getCharsSequence(), selectionStart));
    }

    @Override
    public void commentLine(int line, int offset, Document document, CommentingState state) {
        String suffix = lineSuffix(state.at(line));
        if (!suffix.isEmpty()) document.insertString(document.getLineEndOffset(line), suffix);
        document.insertString(offset, linePrefix(state.at(line)));
    }

    @Override
    public void uncommentLine(int line, int offset, Document document, CommentingState state) {
        if (!isLineCommented(line, offset, document, state)) return;
        int lineEnd = document.getLineEndOffset(line);
        document.deleteString(lineEnd - lineSuffix(state.at(line)).length(), lineEnd);
        document.deleteString(offset, offset + linePrefix(state.at(line)).length());
    }

    @Override
    public boolean isLineCommented(int line, int offset, Document document, CommentingState state) {
        String prefix = linePrefix(state.at(line));
        String suffix = lineSuffix(state.at(line));
        int lineEnd = document.getLineEndOffset(line);
        if (offset + prefix.length() + suffix.length() > lineEnd) return false;
        String text = document.getText(TextRange.create(offset, lineEnd));
        return text.startsWith(prefix) && text.endsWith(suffix);
    }

    @Override
    public String getCommentPrefix(int line, Document document, CommentingState state) {
        return linePrefix(state.at(line));
    }

    @Override
    public TextRange getBlockCommentRange(int selectionStart, int selectionEnd, Document document, CommentingState state) {
        return SelfManagingCommenterUtil.getBlockCommentRange(
                selectionStart,
                selectionEnd,
                document,
                blockPrefix(state.at(0)),
                blockSuffix(state.at(0))
        );
    }

    @Override
    public String getBlockCommentPrefix(int selectionStart, Document document, CommentingState state) {
        return blockPrefix(state.at(0));
    }

    @Override
    public String getBlockCommentSuffix(int selectionEnd, Document document, CommentingState state) {
        return blockSuffix(state.at(0));
    }

    @Override
    public void uncommentBlockComment(int startOffset, int endOffset, Document document, CommentingState state) {
        SelfManagingCommenterUtil.uncommentBlockComment(startOffset, endOffset, document, blockPrefix(state.at(0)), blockSuffix(state.at(0)));
    }

    @Override
    public TextRange insertBlockComment(int startOffset, int endOffset, Document document, CommentingState state) {
        return SelfManagingCommenterUtil.insertBlockComment(startOffset, endOffset, document, blockPrefix(state.at(0)), blockSuffix(state.at(0)));
    }

    private static boolean hasLineComment(Context context) {
        return context == Context.SCRIPT || context == Context.JAVA;
    }

    private static String linePrefix(Context context) {
        return hasLineComment(context) ? CODE_LINE_PREFIX : blockPrefix(context);
    }

    private static String lineSuffix(Context context) {
        return hasLineComment(context) ? "" : blockSuffix(context);
    }

    private static String blockPrefix(Context context) {
        return context == Context.HTML ? HTML_BLOCK_PREFIX : CODE_BLOCK_PREFIX;
    }

    private static String blockSuffix(Context context) {
        return context == Context.HTML ? HTML_BLOCK_SUFFIX : CODE_BLOCK_SUFFIX;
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

    public static final class CommentingState extends CommenterDataHolder {
        private final int startLine;
        private final Context[] contexts;

        private CommentingState(int startLine, Context[] contexts) {
            this.startLine = startLine;
            this.contexts = contexts;
        }

        private Context at(int line) {
            return contexts[Math.max(0, Math.min(line - startLine, contexts.length - 1))];
        }
    }
}
