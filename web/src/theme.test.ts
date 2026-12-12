// @vitest-environment node
import { readFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
import path from 'node:path'
import { compile } from '@tailwindcss/node'
import { describe, expect, it } from 'vitest'

const cssPath = fileURLToPath(new URL('./index.css', import.meta.url))

async function buildClasses(candidates: string[]) {
  const css = await readFile(cssPath, 'utf8')
  const compiler = await compile(css, { base: path.dirname(cssPath), onDependency: () => {} })
  return compiler.build(candidates)
}

describe('Tailwind theme', () => {
  it('defines the three bill status colour tokens', async () => {
    const out = await buildClasses(['bg-status-due', 'text-status-submitted', 'border-status-paid'])

    expect(out).toMatch(/\.bg-status-due\s*\{[^}]*background-color:\s*var\(--color-status-due\)/)
    expect(out).toMatch(/\.text-status-submitted\s*\{[^}]*color:\s*var\(--color-status-submitted\)/)
    expect(out).toMatch(/\.border-status-paid\s*\{[^}]*border-color:\s*var\(--color-status-paid\)/)
    // red, orange and green hues
    expect(out).toContain('--color-status-due: oklch(0.577 0.245 27.325)')
    expect(out).toContain('--color-status-submitted: oklch(0.705 0.213 47.604)')
    expect(out).toContain('--color-status-paid: oklch(0.627 0.194 149.214)')
  })
})
