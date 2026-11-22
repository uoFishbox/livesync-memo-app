import { readFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

export function editorMarkdown() {
    const parserPath = fileURLToPath(import.meta.resolve('@lezer/markdown'))
    let patched = false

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
                patched = true
                return { contents, loader: 'js' }
            })
            builder.onEnd(result => {
                if (!patched && result.errors.length === 0) {
                    return { errors: [{ text: 'The editor bundle did not load the patched Lezer Markdown parser.' }] }
                }
            })
        },
    }
}
