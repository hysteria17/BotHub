import type { ReactNode } from "react";
import { vi } from "vitest";

type Effect = () => void | (() => void);
type Slot = {
  value?: unknown;
  dependencies?: readonly unknown[];
  cleanup?: void | (() => void);
};

const hooks = vi.hoisted(() => ({
  active: undefined as HookRender | undefined,
}));

// Drive component handlers without a browser or a DOM dependency.
export class HookRender {
  private slots: Slot[] = [];
  private effects: (() => void)[] = [];
  private index = 0;

  constructor(private readonly component: () => ReactNode) {}

  render() {
    this.index = 0;
    const previous = hooks.active;
    hooks.active = this;
    let tree: ReactNode;
    try {
      tree = this.component();
    } finally {
      hooks.active = previous;
    }
    for (const effect of this.effects.splice(0)) {
      effect();
    }
    return tree;
  }

  slot(initial?: () => unknown) {
    const index = this.index++;
    return (this.slots[index] ??= { value: initial?.() });
  }

  memo(slot: Slot, dependencies: readonly unknown[]) {
    if (
      dependencies.every((value, index) =>
        Object.is(value, slot.dependencies?.[index]),
      ) &&
      slot.dependencies?.length === dependencies.length
    ) {
      return false;
    }
    slot.dependencies = dependencies;
    return true;
  }

  effect(effect: Effect, dependencies: readonly unknown[]) {
    const slot = this.slot();
    if (this.memo(slot, dependencies)) {
      this.effects.push(() => {
        slot.cleanup?.();
        slot.cleanup = effect();
      });
    }
  }
}

vi.mock("react", async (original) => ({
  ...(await original<typeof import("react")>()),
  useState: (initial: unknown) => {
    const slot = hooks.active!.slot(() =>
      typeof initial === "function" ? initial() : initial,
    );
    return [
      slot.value,
      (next: unknown) => {
        slot.value = typeof next === "function" ? next(slot.value) : next;
      },
    ];
  },
  useRef: (initial: unknown) =>
    hooks.active!.slot(() => ({ current: initial })).value,
  useEffect: (effect: Effect, deps: readonly unknown[]) =>
    hooks.active!.effect(effect, deps),
  useCallback: (callback: unknown, deps: readonly unknown[]) => {
    const active = hooks.active!;
    const slot = active.slot();
    if (active.memo(slot, deps)) {
      slot.value = callback;
    }
    return slot.value;
  },
}));
