import { describe, expect, it } from 'vitest'
import { isPhoneLivePath, isPhoneViewPath, phoneHomePath, phoneHomePathOf } from './phoneViews'

describe('the phone views’ paths', () => {
  it('names Phone home and its views', () => {
    expect(phoneHomePath(18)).toBe('/projects/18/phone')
    expect(isPhoneViewPath('/projects/18/phone')).toBe(true)
    expect(isPhoneViewPath('/projects/18/phone/check')).toBe(true)
    expect(isPhoneViewPath('/phone')).toBe(true)
    expect(isPhoneViewPath('/projects/18')).toBe(false)
    expect(isPhoneViewPath('/projects/18/phones')).toBe(false)
  })

  it('takes Show and Busk, and none of the other live views', () => {
    expect(isPhoneLivePath('/projects/18/show')).toBe(true)
    expect(isPhoneLivePath('/projects/18/show/stacks/3/table')).toBe(true)
    expect(isPhoneLivePath('/projects/18/busk')).toBe(true)
    expect(isPhoneLivePath('/projects/18/programmer')).toBe(false)
    expect(isPhoneLivePath('/projects/18/prompt-book')).toBe(false)
    expect(isPhoneLivePath('/projects/18/showcase')).toBe(false)
  })

  it('sends Home to the project the path names, else the bare redirect', () => {
    expect(phoneHomePathOf('/projects/18/busk')).toBe('/projects/18/phone')
    expect(phoneHomePathOf('/projects/18')).toBe('/projects/18/phone')
    expect(phoneHomePathOf('/show')).toBe('/phone')
  })
})
