import '@testing-library/jest-dom/vitest';
import { notifications } from '@mantine/notifications';
import { afterEach } from 'vitest';

// Mantine reads these browser APIs, which jsdom does not provide.
window.matchMedia =
  window.matchMedia ??
  ((query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => {},
    removeListener: () => {},
    addEventListener: () => {},
    removeEventListener: () => {},
    dispatchEvent: () => false,
  }));

class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}
globalThis.ResizeObserver = globalThis.ResizeObserver ?? ResizeObserverStub;

window.HTMLElement.prototype.scrollIntoView = window.HTMLElement.prototype.scrollIntoView ?? (() => {});

// Autosizing textareas listen for web fonts loading.
Object.defineProperty(document, 'fonts', {
  value: { addEventListener: () => {}, removeEventListener: () => {}, ready: Promise.resolve() },
  configurable: true,
});

// Mantine keeps notifications in one store for the whole test file and shows a limited number at once, so leftovers
// from one test could queue another test's message out of sight. Start every test with none.
afterEach(() => {
  notifications.clean();
});
