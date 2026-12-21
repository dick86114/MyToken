import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import guideJson from './selection-guide.json'
import type { SelectionGuide } from '../selection/types'

const guide = guideJson as unknown as SelectionGuide

const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/

function isValidDate(value: string): boolean {
  if (!ISO_DATE.test(value)) return false
  const parsed = Date.parse(`${value}T00:00:00Z`)
  return Number.isFinite(parsed) && new Date(parsed).toISOString().slice(0, 10) === value
}

function contractProviderIds(): string[] {
  const url = new URL(
    '../../../../shared/provider-contracts/provider-capabilities.json',
    import.meta.url,
  )
  const raw = JSON.parse(readFileSync(url, 'utf8')) as {
    providers?: Array<{ providerId?: string }>
  }
  return (raw.providers ?? [])
    .map((entry) => entry.providerId)
    .filter((id): id is string => typeof id === 'string' && id.length > 0)
}

describe('selection-guide.json', () => {
  const sourceIds = new Set(guide.sources.map((source) => source.id))

  it('declares a versioned schema and valid snapshot date', () => {
    expect(guide.schemaVersion).toBe(1)
    expect(isValidDate(guide.updatedAt)).toBe(true)
    expect(guide.sources.length).toBeGreaterThan(0)
    const ids = guide.sources.map((source) => source.id)
    expect(new Set(ids).size).toBe(ids.length)
    expect(sourceIds.has('editorial')).toBe(true)
    expect(sourceIds.has('openrouter-models')).toBe(true)
    for (const source of guide.sources) {
      expect(source.id).not.toBe('')
      expect(source.name).not.toBe('')
      expect(isValidDate(source.accessedAt)).toBe(true)
      if (source.url !== null) expect(source.url).toMatch(/^https:\/\//)
    }
  })

  it('covers every providerId in shared provider-capabilities.json plus grsai', () => {
    const expected = new Set([...contractProviderIds(), 'grsai'])
    expect(expected.size).toBeGreaterThanOrEqual(12)
    const covered = new Set(guide.platforms.flatMap((platform) => platform.providerIds))
    for (const providerId of expected) {
      expect(covered.has(providerId), `missing platform for providerId ${providerId}`).toBe(true)
    }
    for (const providerId of covered) {
      expect(expected.has(providerId), `unexpected providerId ${providerId}`).toBe(true)
    }
  })

  it('has unique platform ids and complete editorial fields', () => {
    const ids = guide.platforms.map((platform) => platform.id)
    expect(new Set(ids).size).toBe(ids.length)
    const categories = new Set(guide.platforms.map((platform) => platform.category))
    expect(categories.has('official')).toBe(true)
    expect(categories.has('relay')).toBe(true)
    expect(categories.has('plan')).toBe(true)
    for (const platform of guide.platforms) {
      expect(platform.name).not.toBe('')
      expect(platform.providerIds.length).toBeGreaterThan(0)
      expect(['relay', 'official', 'plan']).toContain(platform.category)
      expect(platform.tagline).not.toBe('')
      expect(platform.billing).not.toBe('')
      expect(platform.pros.length).toBeGreaterThan(0)
      expect(platform.cons.length).toBeGreaterThan(0)
      expect(platform.bestFor.length).toBeGreaterThan(0)
      expect(platform.website).toMatch(/^https:\/\//)
      if (platform.pricingUrl !== null) expect(platform.pricingUrl).toMatch(/^https:\/\//)
      expect(isValidDate(platform.updatedAt)).toBe(true)
      expect(platform.sourceRefs.length).toBeGreaterThan(0)
      for (const ref of platform.sourceRefs) expect(sourceIds.has(ref)).toBe(true)
      for (const task of platform.taskFocus ?? []) {
        expect(guide.taskProfiles.some((profile) => profile.id === task)).toBe(true)
      }
    }
  })

  it('includes 30–50 curated models covering text, code, reasoning, image and video', () => {
    expect(guide.models.length).toBeGreaterThanOrEqual(30)
    expect(guide.models.length).toBeLessThanOrEqual(50)
    const ids = guide.models.map((model) => model.id)
    expect(new Set(ids).size).toBe(ids.length)
    const taskIds = new Set(guide.taskProfiles.map((profile) => profile.id))
    expect(taskIds.has('coding')).toBe(true)
    expect(taskIds.has('reasoning')).toBe(true)
    expect(taskIds.has('image')).toBe(true)
    expect(taskIds.has('video')).toBe(true)
    expect(guide.models.some((model) => model.modalities.includes('text'))).toBe(true)
    expect(guide.models.some((model) => model.modalities.includes('image'))).toBe(true)
    expect(guide.models.some((model) => model.modalities.includes('video'))).toBe(true)
    for (const slide of ['coding', 'chat', 'writing', 'reasoning', 'image', 'video']) {
      expect(guide.models.some((model) => model.tasks.includes(slide)), slide).toBe(true)
    }
    for (const model of guide.models) {
      expect(model.name).not.toBe('')
      expect(model.vendor).not.toBe('')
      expect(model.modalities.length).toBeGreaterThan(0)
      for (const modality of model.modalities) {
        expect(['text', 'image', 'video']).toContain(modality)
      }
      expect(model.tasks.length).toBeGreaterThan(0)
      for (const task of model.tasks) expect(taskIds.has(task)).toBe(true)
      expect(Number.isFinite(model.contextK)).toBe(true)
      expect(model.contextK).toBeGreaterThan(0)
      expect(model.sourceRefs.length).toBeGreaterThan(0)
      for (const ref of model.sourceRefs) expect(sourceIds.has(ref)).toBe(true)
    }
  })

  it('gives every model metric a finite value, a known sourceRef and a valid asOf date', () => {
    let priced = 0
    let speeded = 0
    let qualityScored = 0
    for (const model of guide.models) {
      if (model.price) {
        priced += 1
        expect(Number.isFinite(model.price.inputPerM)).toBe(true)
        expect(Number.isFinite(model.price.outputPerM)).toBe(true)
        expect(model.price.inputPerM).toBeGreaterThanOrEqual(0)
        expect(model.price.outputPerM).toBeGreaterThanOrEqual(0)
        expect(model.price.currency).toBe('USD')
        expect(sourceIds.has(model.price.sourceRef)).toBe(true)
        expect(isValidDate(model.price.asOf)).toBe(true)
      }
      if (model.speed) {
        speeded += 1
        expect(Number.isFinite(model.speed.tokensPerSecond)).toBe(true)
        expect(model.speed.tokensPerSecond).toBeGreaterThan(0)
        expect(sourceIds.has(model.speed.sourceRef)).toBe(true)
        expect(isValidDate(model.speed.asOf)).toBe(true)
      }
      if (model.quality) {
        qualityScored += 1
        expect(Number.isFinite(model.quality.score)).toBe(true)
        expect(model.quality.score).toBeGreaterThanOrEqual(0)
        expect(model.quality.score).toBeLessThanOrEqual(100)
        expect(model.quality.scale).not.toBe('')
        expect(sourceIds.has(model.quality.sourceRef)).toBe(true)
        expect(isValidDate(model.quality.asOf)).toBe(true)
      }
    }
    // Most text models have a public price snapshot; missing speed/quality is allowed.
    expect(priced).toBe(guide.models.length)
    expect(speeded).toBeGreaterThan(0)
    expect(speeded).toBeLessThanOrEqual(guide.models.length)
    expect(qualityScored).toBeGreaterThan(0)
  })

  it('defines task profiles and three labeled tiers and never embeds credentials', () => {
    const profileIds = guide.taskProfiles.map((profile) => profile.id)
    expect(new Set(profileIds).size).toBe(profileIds.length)
    for (const profile of guide.taskProfiles) {
      expect(profile.label).not.toBe('')
      expect(profile.description).not.toBe('')
    }
    for (const tier of ['economy', 'balanced', 'quality'] as const) {
      expect(guide.tiers[tier]?.label).not.toBe('')
    }
    const raw = JSON.stringify(guide)
    expect(raw).not.toMatch(/sk-[A-Za-z0-9]{8,}/)
    expect(raw).not.toMatch(/Bearer\s+[A-Za-z0-9._-]{8,}/)
    expect(raw).not.toMatch(/"apiKey"|"api_key"|"secret"/i)
  })
})
