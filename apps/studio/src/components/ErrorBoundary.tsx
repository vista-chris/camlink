import { Component, type ErrorInfo, type ReactNode } from 'react';

export class ErrorBoundary extends Component<{ children: ReactNode }, { error: Error | null }> {
  override state = { error: null as Error | null };

  static getDerivedStateFromError(error: Error) {
    return { error };
  }

  override componentDidCatch(error: Error, info: ErrorInfo) {
    console.error('CamLink UI error', error, info);
  }

  override render() {
    if (this.state.error) {
      return (
        <div style={{ minHeight: '100dvh', display: 'grid', placeItems: 'center', padding: 24, background: '#0B0D10', color: '#F8FAFC' }}>
          <div style={{ maxWidth: 420, textAlign: 'center' }}>
            <h1 style={{ fontSize: 22 }}>Something went wrong</h1>
            <p style={{ color: '#94A3B8', fontSize: 13 }}>
              The studio hit an unexpected refresh. Reload the page to restart the camera preview.
            </p>
            <button
              type="button"
              style={{ marginTop: 12, padding: '12px 18px', borderRadius: 12, background: '#3B82F6', color: '#fff', fontWeight: 600 }}
              onClick={() => window.location.reload()}
            >
              Reload studio
            </button>
          </div>
        </div>
      );
    }
    return this.props.children;
  }
}
