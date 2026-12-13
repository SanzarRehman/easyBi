import { Injectable } from '@angular/core';

/** The message the sign-in window posts to the embed that opened it. */
export const SIGNED_IN_MESSAGE = 'easybi:signed-in';
const ATTEMPT_KEY = 'easybi.embed.signInAttempt';

/**
 * What a SECURE embed needs from the browser window: a top-level sign-in window (an iframe often cannot sign in itself:
 * the identity provider refuses to be framed and cookies may be blocked), a reload once it reports back, and a note
 * that a sign-in was tried, so the page can tell "not signed in" from "the browser does not share the sign-in".
 * A service so tests can replace it.
 */
@Injectable({ providedIn: 'root' })
export class EmbedBrowser {
  /** Opens the sign-in window; false when a pop-up blocker stopped it. */
  openSignIn(onDone: () => void): boolean {
    const popup = window.open('/embed/signed-in', 'easybi-sign-in', 'popup,width=520,height=680');
    if (!popup) return false;
    const onMessage = (event: MessageEvent) => {
      if (event.origin === window.location.origin && event.data?.type === SIGNED_IN_MESSAGE) finish();
    };
    const timer = window.setInterval(() => popup.closed && finish(), 1000);
    const finish = () => {
      window.clearInterval(timer);
      window.removeEventListener('message', onMessage);
      onDone();
    };
    window.addEventListener('message', onMessage);
    return true;
  }

  reload(): void {
    window.location.reload();
  }

  markSignInAttempt(): void {
    try {
      window.sessionStorage.setItem(ATTEMPT_KEY, '1');
    } catch {
      // Storage blocked in this frame: the page just cannot tell a failed attempt apart.
    }
  }

  /** Whether a sign-in was tried before this load (read once). */
  consumeSignInAttempt(): boolean {
    try {
      const tried = window.sessionStorage.getItem(ATTEMPT_KEY) === '1';
      window.sessionStorage.removeItem(ATTEMPT_KEY);
      return tried;
    } catch {
      return false;
    }
  }

  /** Tells the embed that opened this window that the user is signed in, then closes it. */
  notifyOpener(): boolean {
    const opener = window.opener as Window | null;
    if (!opener) return false;
    opener.postMessage({ type: SIGNED_IN_MESSAGE }, window.location.origin);
    window.setTimeout(() => window.close(), 300);
    return true;
  }
}
