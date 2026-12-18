/*
 * Hello Minecraft! Launcher
 * Copyright (C) 2021  huangyuhui <huanghongxun2008@126.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.jackhuang.hmcl.ai;

import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.*;
import javafx.scene.text.TextFlow;
import org.commonmark.node.*;
import org.commonmark.parser.Parser;
import org.commonmark.ext.gfm.tables.*;
import org.jackhuang.hmcl.ui.Controllers;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.util.List;

/// Renders CommonMark as native JavaFX nodes, with no browser, script execution, or remote image fetching.
@NotNullByDefault
public final class AiMarkdown {
    /// CommonMark parser with native table support.
    private static final Parser PARSER = Parser.builder().extensions(List.of(TablesExtension.create())).build();

    /// Utility class.
    private AiMarkdown() { }

    /// Renders block structure, selectable code, links, emphasis, lists, and tables.
    public static VBox render(String markdown) {
        VBox body = new VBox(9);
        body.getStyleClass().add("ai-markdown");
        blocks(PARSER.parse(markdown), body);
        AiI18n.watchTree(body);
        return body;
    }

    /// Traverses block-level CommonMark nodes without interpreting raw HTML.
    private static void blocks(Node parent, VBox target) {
        for (@Nullable Node node = parent.getFirstChild(); node != null; node = node.getNext()) {
            if (node instanceof Heading heading) {
                TextFlow flow = flow(node);
                flow.getStyleClass().add("ai-heading-" + heading.getLevel());
                target.getChildren().add(flow);
            } else if (node instanceof Paragraph) {
                target.getChildren().add(flow(node));
            } else if (node instanceof FencedCodeBlock code) {
                target.getChildren().add(code(code.getLiteral(), code.getInfo()));
            } else if (node instanceof IndentedCodeBlock code) {
                target.getChildren().add(code(code.getLiteral(), ""));
            } else if (node instanceof BulletList || node instanceof OrderedList) {
                int index = node instanceof OrderedList ordered ? ordered.getStartNumber() : 1;
                VBox list = new VBox(7);
                for (@Nullable Node item = node.getFirstChild(); item != null; item = item.getNext()) {
                    Label marker = new Label(node instanceof OrderedList ? (index++) + "." : "•");
                    marker.getStyleClass().add("ai-list-marker");
                    marker.setMinWidth(20);
                    VBox contents = new VBox(5);
                    blocks(item, contents);
                    HBox row = new HBox(5, marker, contents);
                    HBox.setHgrow(contents, Priority.ALWAYS);
                    list.getChildren().add(row);
                }
                target.getChildren().add(list);
            } else if (node instanceof BlockQuote) {
                VBox quote = new VBox(7);
                quote.getStyleClass().add("ai-quote");
                blocks(node, quote);
                target.getChildren().add(quote);
            } else if (node instanceof ThematicBreak) {
                target.getChildren().add(new Separator());
            } else if (node instanceof TableBlock) {
                target.getChildren().add(table(node));
            } else if (node instanceof HtmlBlock html) {
                target.getChildren().add(plain(html.getLiteral()));
            } else blocks(node, target);
        }
    }

    /// Creates wrapping inline content with theme-aware text colors.
    private static TextFlow flow(Node node) {
        TextFlow flow = new AiSelectableText();
        flow.setLineSpacing(5);
        inline(node, flow, false, false, null);
        return flow;
    }

    /// Applies inherited inline styles while treating destinations only as validated links.
    private static void inline(Node parent, TextFlow target, boolean bold, boolean italic, @Nullable String link) {
        for (@Nullable Node node = parent.getFirstChild(); node != null; node = node.getNext()) {
            if (node instanceof StrongEmphasis) inline(node, target, true, italic, link);
            else if (node instanceof Emphasis) inline(node, target, bold, true, link);
            else if (node instanceof Link anchor) inline(node, target, bold, italic, anchor.getDestination());
            else if (node instanceof org.commonmark.node.Text text) target.getChildren().add(span(text.getLiteral(), bold, italic, false, link));
            else if (node instanceof Code code) target.getChildren().add(span(code.getLiteral(), bold, italic, true, null));
            else if (node instanceof SoftLineBreak || node instanceof HardLineBreak) target.getChildren().add(span("\n", false, false, false, null));
            else if (node instanceof HtmlInline html) target.getChildren().add(span(html.getLiteral(), false, false, false, null));
            else if (node instanceof org.commonmark.node.Image image) {
                target.getChildren().add(span("[图片：", false, false, false, null));
                inline(image, target, false, false, null);
                target.getChildren().add(span("]", false, false, false, null));
            } else inline(node, target, bold, italic, link);
        }
    }

    /// Creates one styled span; unsafe URL schemes remain inert text.
    private static javafx.scene.text.Text span(String value, boolean bold, boolean italic, boolean code, @Nullable String link) {
        javafx.scene.text.Text text = new javafx.scene.text.Text(value);
        text.getStyleClass().add(code ? "ai-inline-code" : "ai-inline");
        text.setStyle((bold ? "-fx-font-weight: bold;" : "") + (italic ? "-fx-font-style: italic;" : ""));
        if (link != null && safeLink(link)) {
            AiLinkBindings.install(text, link, Controllers::onHyperlinkAction);
        }
        return text;
    }

    /// Allows only external HTTP(S) links, preventing local-file and executable URI actions.
    public static boolean safeLink(String value) {
        try {
            URI uri = URI.create(value);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException ignored) { return false; }
    }

    /// Creates a code panel with its own copy action and bounded vertical size.
    private static VBox code(String source, String language) {
        Label label = new Label(language.isBlank() ? "代码" : language);
        Button copy = new Button("复制代码");
        copy.getStyleClass().add("ai-text-button");
        copy.setOnAction(event -> copy(source));
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(8, label, spacer, copy);
        TextArea area = new TextArea(source.stripTrailing());
        area.setEditable(false);
        area.setWrapText(false);
        area.setPrefRowCount(Math.max(2, Math.min(12, source.split("\n").length)));
        area.getStyleClass().add("ai-code");
        VBox box = new VBox(7, header, area);
        box.getStyleClass().add("ai-code-panel");
        return box;
    }

    /// Renders table rows natively with a bounded number of cells.
    private static GridPane table(Node table) {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("ai-table");
        int rowIndex = 0;
        for (@Nullable Node section = table.getFirstChild(); section != null; section = section.getNext()) {
            for (@Nullable Node row = section.getFirstChild(); row != null && rowIndex < 40; row = row.getNext()) {
                int column = 0;
                for (@Nullable Node cell = row.getFirstChild(); cell != null && column < 10; cell = cell.getNext()) {
                    StackPane box = new StackPane(flow(cell));
                    box.getStyleClass().add(section instanceof TableHead ? "ai-table-head" : "ai-table-cell");
                    box.setPadding(new Insets(8));
                    grid.add(box, column++, rowIndex);
                    GridPane.setHgrow(box, Priority.ALWAYS);
                }
                rowIndex++;
            }
        }
        return grid;
    }

    /// Displays literal fallback text without interpreting markup.
    private static TextFlow plain(String value) { AiSelectableText text = new AiSelectableText(); text.getChildren().add(span(value, false, false, false, null)); return text; }

    /// Copies text only; no command is executed or automatically pasted.
    public static void copy(String text) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }
}
