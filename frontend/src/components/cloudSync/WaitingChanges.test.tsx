// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react"
import type { WaitingReview } from "@/store/cloudSync"

let reviews: WaitingReview[] = []
const read = vi.fn()
const takeCalls = vi.fn()
let takeAnswers: Array<() => Promise<unknown>> = []

vi.mock("@/store/cloudSync", async () => {
  const { useCallback, useState } = await import("react")
  return {
    useLazyCloudSyncWaitingReviewQuery: () => {
      const [data, setData] = useState<WaitingReview | undefined>()
      const trigger = useCallback((projectId: number) => {
        read(projectId)
        setData(was => reviews.shift() ?? was)
      }, [])
      return [trigger, { data, isFetching: false, error: undefined }]
    },
    useCloudSyncTakeMutation: () => [
      (arg: unknown) => {
        takeCalls(arg)
        const answer =
          takeAnswers.shift() ??
          (() => Promise.reject(new Error("no answer queued")))
        return { unwrap: answer }
      },
      { isLoading: false },
    ],
    useCloudSyncWaitingQuery: () => ({ data: undefined }),
  }
})
vi.mock("react-redux", () => ({ useDispatch: () => vi.fn() }))
vi.mock("@/api/lightingApi", () => ({
  lightingApi: {
    cloudSync: { subscribeWaiting: () => ({ unsubscribe: () => {} }) },
  },
}))

const toastSuccess = vi.fn()
const toastWarning = vi.fn()
vi.mock("sonner", () => ({
  toast: {
    success: (...args: unknown[]) => toastSuccess(...args),
    warning: (...args: unknown[]) => toastWarning(...args),
    error: vi.fn(),
  },
}))

import { WaitingChangesDialog, waitingSentence } from "./WaitingChanges"

const QUIET: WaitingReview = {
  count: 1,
  from: ["Office desk"],
  showOn: true,
  token: "token-1",
  kinds: [
    {
      folder: "cueStacks",
      noun: "stack",
      plural: "stacks",
      records: [{ uuid: "s1", label: "Stack “Act 2”", change: "CHANGED" }],
    },
  ],
  moves: [],
  fixtures: [],
  reloadsShow: false,
  mayHoldGo: false,
}

const MOVING: WaitingReview = {
  ...QUIET,
  count: 3,
  from: ["Office desk", "Hall desk"],
  token: "token-2",
  kinds: [
    {
      folder: "cueStacks",
      noun: "stack",
      plural: "stacks",
      records: [{ uuid: "s1", label: "Stack “Act 1”", change: "REMOVED" }],
    },
    {
      folder: "fixturePatches",
      noun: "fixture",
      plural: "fixtures",
      records: [{ uuid: "f1", label: "Fixture “hex-9”", change: "ADDED" }],
    },
  ],
  moves: ["The running stack “Act 1” stops"],
  fixtures: ["Fixture “hex-9”"],
  mayHoldGo: true,
}

function open(onOpenChange = vi.fn()) {
  render(
    <WaitingChangesDialog projectId={7} open onOpenChange={onOpenChange} />,
  )
  return onOpenChange
}

beforeEach(() => {
  reviews = []
  takeAnswers = []
  read.mockClear()
  takeCalls.mockClear()
  toastSuccess.mockClear()
  toastWarning.mockClear()
})

afterEach(cleanup)

describe("waitingSentence", () => {
  it("names one desk, two, and none", () => {
    expect(waitingSentence(3, ["Office desk"])).toBe(
      "3 changes waiting from Office desk",
    )
    expect(waitingSentence(1, ["Office desk", "Hall desk"])).toBe(
      "1 change waiting from Office desk and Hall desk",
    )
    expect(waitingSentence(2, [])).toBe("2 changes waiting from other desks")
  })
})

describe("WaitingChangesDialog", () => {
  it("says nothing on stage moves when nothing does", () => {
    reviews = [QUIET]
    open()
    expect(screen.getByText("1 change waiting from Office desk")).toBeTruthy()
    expect(screen.getByText("Nothing on stage moves.")).toBeTruthy()
    expect(screen.getByText("Stack “Act 2”")).toBeTruthy()
    expect(document.querySelector("[data-waiting-fixtures]")).toBeNull()
  })

  it("names what would move, the fixtures that reload, and that a GO may wait", () => {
    reviews = [MOVING]
    open()
    expect(screen.getByText("The running stack “Act 1” stops")).toBeTruthy()
    expect(
      document.querySelector("[data-waiting-fixtures]")?.textContent,
    ).toContain("Fixture “hex-9”")
    expect(screen.getByText(/a GO may wait/)).toBeTruthy()
    expect(screen.getByText("deleted")).toBeTruthy()
    expect(screen.getByText("new")).toBeTruthy()
  })

  it("takes them held to the token it showed, and closes", async () => {
    reviews = [QUIET]
    takeAnswers = [
      () => Promise.resolve({ message: "Pulled 1 commit(s) from remote." }),
    ]
    const onOpenChange = open()
    fireEvent.click(screen.getByText("Take them now"))
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false))
    expect(takeCalls).toHaveBeenCalledWith({ projectId: 7, expect: "token-1" })
  })

  it("asks again when what waits changed since it opened", async () => {
    reviews = [QUIET, MOVING]
    takeAnswers = [
      () =>
        Promise.reject({
          status: 409,
          data: { code: "WAITING_CHANGED", error: "changed" },
        }),
    ]
    const onOpenChange = open()
    fireEvent.click(screen.getByText("Take them now"))
    await waitFor(() => expect(read).toHaveBeenCalledTimes(2))
    expect(onOpenChange).not.toHaveBeenCalledWith(false)
    expect(
      screen.getByText(/What is waiting changed since this opened/),
    ).toBeTruthy()
  })

  it("warns rather than says it took them when the take met conflicts", async () => {
    reviews = [QUIET]
    takeAnswers = [
      () => Promise.resolve({ outcome: "CONFLICTS_PENDING", message: "1 conflict to resolve." }),
    ]
    const onOpenChange = open()
    fireEvent.click(screen.getByText("Take them now"))
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false))
    expect(toastWarning).toHaveBeenCalledWith("1 conflict to resolve.", expect.anything())
    expect(toastSuccess).not.toHaveBeenCalled()
  })

  it("applies a conflict held to the token it showed", async () => {
    reviews = [QUIET]
    const onApply = vi.fn(() => Promise.resolve({ outcome: "MERGED", message: "Merged." }))
    const onOpenChange = vi.fn()
    render(<WaitingChangesDialog projectId={7} open onOpenChange={onOpenChange} onApply={onApply as never} />)
    fireEvent.click(screen.getByText("Apply now"))
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false))
    expect(onApply).toHaveBeenCalledWith("token-1")
    expect(takeCalls).not.toHaveBeenCalled()
  })

  it("says nothing of other desks' comes in when the choices keep this desk's", () => {
    reviews = [{ ...QUIET, count: 0, from: [], kinds: [] }]
    render(<WaitingChangesDialog projectId={7} open onOpenChange={vi.fn()} onApply={vi.fn() as never} />)
    expect(screen.getByText(/brings none of other desks' changes/)).toBeTruthy()
    expect(screen.getByText(/keep this desk's version/)).toBeTruthy()
    expect(screen.queryByText("Nothing is waiting now.")).toBeNull()
  })
})
