import { readFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

export function editorMarkdown() {
    const parserPath = fileURLToPath(import.meta.resolve('@lezer/markdown'))
    let patchedParser = false
    let patchedImagePreview = false

    return {
        name: 'editor-markdown',
        setup(builder) {
            builder.onLoad({ filter: /[/\\]@lezer[/\\]markdown[/\\]dist[/\\]index\.js$/ }, async ({ path }) => {
                if (path !== parserPath) return
                const source = await readFile(path, 'utf8')
                const bulletList = /^function isBulletList\(line, cx, breaking\) \{/m
                if (!bulletList.test(source)) {
                    throw new Error('The Lezer Markdown bullet parser changed. Review the editor list rule.')
                }

                // Keep the syntax tree shared by live preview and list editing. A hyphen
                // starts a list as soon as its next character is an ASCII space.
                const contents = source.replace(bulletList, declaration => `${declaration}
    if (line.next === 45) return line.text.charCodeAt(line.pos + 1) === 32 ? 1 : -1;`)
                patchedParser = true
                return { contents, loader: 'js' }
            })
            builder.onLoad({
                filter: /[/\\]@type32[/\\]codemirror-rich-obsidian-editor[/\\].*[/\\]proseLinkCodemirrorViewPlugin\.js$/,
            }, async ({ path }) => {
                const source = await readFile(path, 'utf8')
                const imageDecoration = `    if (node.name === "Image") {
      if (active) return false;
      const url = n.getChild("URL");
      const open = n.getChildren("LinkMark")[0];
      if (!url) return false;
      const alt = open ? state.doc.sliceString(open.to, Math.max(open.to, url.from - 2)) : void 0;
      out.push(Decoration.replace({
        widget: new EmbedWidget(image, { filePath: state.doc.sliceString(url.from, url.to), display: alt }, node.from, node.to),
        block: true
      }).range(node.from, node.to));
      return false;
    }`
                if (!source.includes(imageDecoration)) {
                    throw new Error('The editor image plugin changed. Review the image preview.')
                }

                // Render an image used as the entire link label before the link handler skips its children.
                // When selected, leave the full Markdown editable above the preview.
                const contents = source.replace(imageDecoration, `    const linkedImage = node.name === "Link" ? n.getChild("Image") : null;
    const imageNode = node.name === "Image" ? n :
      linkedImage && linkedImage.from === n.from + 1 && state.doc.sliceString(linkedImage.to, linkedImage.to + 1) === "]"
        ? linkedImage : null;
    if (imageNode) {
      const url = imageNode.getChild("URL");
      if (!url) return false;
      const alt = state.doc.sliceString(imageNode.from + 2, imageNode.getChildren("LinkMark")[1].from);
      const widget = new EmbedWidget(image, { filePath: state.doc.sliceString(url.from, url.to), display: alt }, node.from, node.to);
      if (active) {
        out.push(Decoration.widget({ widget, block: true, side: 1 }).range(state.doc.lineAt(node.to).to));
      } else {
        out.push(Decoration.replace({ widget, block: true }).range(node.from, node.to));
      }
      return false;
    }`)
                patchedImagePreview = true
                return { contents, loader: 'js' }
            })
            builder.onEnd(result => {
                if (result.errors.length > 0) return
                if (!patchedParser) {
                    return { errors: [{ text: 'The editor bundle did not load the patched Lezer Markdown parser.' }] }
                }
                if (!patchedImagePreview) {
                    return { errors: [{ text: 'The editor bundle did not load the patched image preview.' }] }
                }
            })
        },
    }
}
