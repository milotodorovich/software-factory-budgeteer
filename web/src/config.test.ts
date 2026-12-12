// @vitest-environment node
import { readFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import config from '../vite.config'

const read = (rel: string) => readFile(fileURLToPath(new URL(rel, import.meta.url)), 'utf8')

describe('vite config', () => {
  it('proxies /api to the API on localhost:3000 in development', () => {
    expect(config.server?.proxy?.['/api']).toBe('http://localhost:3000')
  })

  it('builds into the API resources/public folder, emptying it first', () => {
    expect(config.build?.outDir).toBe('../api/resources/public')
    expect(config.build?.emptyOutDir).toBe(true)
  })
})

describe('no outside origins at runtime', () => {
  it('index.html and the stylesheet load nothing from another origin', async () => {
    for (const file of ['../index.html', './index.css']) {
      const text = await read(file)
      expect(text, file).not.toMatch(/(src|href)\s*=\s*["'](https?:)?\/\//i)
      expect(text, file).not.toMatch(/@import\s+(url\()?["']?(https?:)?\/\//i)
      expect(text, file).not.toMatch(/url\(\s*["']?(https?:)?\/\//i)
    }
  })
})
