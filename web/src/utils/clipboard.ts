interface AndroidClipboardBridge {
  copyText?: (text: string) => boolean;
  readClipboard?: () => string;
}

function androidBridge(): AndroidClipboardBridge | undefined {
  return (window as Window & { AndroidBridge?: AndroidClipboardBridge }).AndroidBridge;
}

/**
 * Copies text to the system clipboard reliably on Android WebView (via native bridge),
 * HTTPS/localhost (navigator.clipboard), and plain HTTP LAN origins (execCommand fallback).
 */
export async function copyToClipboard(text: string): Promise<boolean> {
  const bridge = androidBridge();
  if (bridge?.copyText) {
    try {
      if (bridge.copyText(text)) return true;
    } catch {
      // Fallback below
    }
  }

  if (window.isSecureContext && navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      // Fallback to execCommand below
    }
  }

  const ta = document.createElement('textarea');
  ta.value = text;
  ta.setAttribute('readonly', '');
  ta.style.position = 'fixed';
  ta.style.top = '-9999px';
  ta.style.left = '-9999px';
  ta.style.opacity = '0';
  document.body.appendChild(ta);

  const selection = document.getSelection();
  const prevRange = selection && selection.rangeCount > 0 ? selection.getRangeAt(0) : null;

  ta.focus();
  ta.select();
  ta.setSelectionRange(0, text.length);

  let ok = false;
  try {
    ok = document.execCommand('copy');
  } catch {
    ok = false;
  } finally {
    document.body.removeChild(ta);
    if (prevRange && selection) {
      selection.removeAllRanges();
      selection.addRange(prevRange);
    }
  }
  return ok;
}

export async function readFromClipboard(): Promise<string> {
  const bridge = androidBridge();
  if (bridge?.readClipboard) {
    try {
      return bridge.readClipboard() || '';
    } catch {
      // Fallback below
    }
  }
  if (window.isSecureContext && navigator.clipboard?.readText) {
    try {
      return await navigator.clipboard.readText();
    } catch {
      return '';
    }
  }
  return '';
}
