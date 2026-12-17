import { ComponentFixture, TestBed } from '@angular/core/testing';
import { SimpleChange } from '@angular/core';
import { MermaidDiagramComponent } from './mermaid-diagram.component';

// Jest cannot load mermaid's ESM entry (its ESM-only dependencies, e.g. khroma, are not transformed),
// so `import('mermaid')` is routed to the real engine from mermaid's own pre-bundled script. That
// script assigns a top-level `var` meant to become a browser global, so it is evaluated in the
// global scope (not as a CommonJS module). Only the module resolution is substituted; the
// engine, the component and its sanitizer path are real.
jest.mock('mermaid', () => {
  const fs = jest.requireActual('fs');
  const path = jest.requireActual('path');
  const bundle: string = fs.readFileSync(
    path.resolve('node_modules/mermaid/dist/mermaid.min.js'),
    'utf8',
  );
  (0, eval)(bundle.replace('"use strict";', ''));
  return { __esModule: true, default: (globalThis as unknown as { mermaid: unknown }).mermaid };
});

/**
 * Guards the mermaid render path (dynamic import → initialize → render → SVG in the DOM) so a
 * mermaid upgrade that breaks diagram output fails here, not in the browser.
 */
describe('MermaidDiagramComponent', () => {
  let fixture: ComponentFixture<MermaidDiagramComponent>;
  let component: MermaidDiagramComponent;
  const svgProto = SVGElement.prototype as unknown as { getBBox?: () => unknown };
  const originalGetBBox = svgProto.getBBox;

  beforeAll(() => {
    // jsdom does no layout; mermaid measures text with getBBox, so give it a fixed box.
    svgProto.getBBox = () => ({ x: 0, y: 0, width: 80, height: 20 });
  });

  afterAll(() => {
    svgProto.getBBox = originalGetBBox;
  });

  beforeEach(() => {
    TestBed.configureTestingModule({ declarations: [MermaidDiagramComponent] });
    fixture = TestBed.createComponent(MermaidDiagramComponent);
    component = fixture.componentInstance;
  });

  async function setDefinition(definition: string): Promise<void> {
    component.definition = definition;
    component.ngOnChanges({ definition: new SimpleChange('', definition, false) });
    // render() awaits a dynamic import and mermaid's async render.
    await new Promise<void>((resolve) => {
      const started = Date.now();
      const poll = () => {
        if (component.svg || Date.now() - started > 15000) {
          resolve();
        } else {
          setTimeout(poll, 50);
        }
      };
      poll();
    });
    fixture.detectChanges();
  }

  it('renders a simple flowchart to an SVG', async () => {
    await setDefinition('graph TD\n  A[Water] --> B[Check soil]');

    const svg = fixture.nativeElement.querySelector('.mermaid-content svg');
    expect(svg).not.toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Water');
    expect(fixture.nativeElement.textContent).toContain('Check soil');
  }, 30000);

  it('renders nothing for malformed syntax instead of throwing', async () => {
    component.definition = 'this is not a diagram ((((';
    component.ngOnChanges({ definition: new SimpleChange('', component.definition, false) });
    await new Promise((resolve) => setTimeout(resolve, 2000));
    fixture.detectChanges();

    expect(component.svg).toBeNull();
    expect(fixture.nativeElement.querySelector('svg')).toBeNull();
  }, 30000);
});
