import { TestBed } from '@angular/core/testing';
import { NO_ERRORS_SCHEMA } from '@angular/core';
import { Router } from '@angular/router';
import { of } from 'rxjs';
import { AiErrorService } from '../../../../core/services/ai-error.service';
import { SharedModule } from '../../../../shared/shared.module';
import { IdentificationService } from '../../services/identification.service';
import { PlantNetCandidateDto, SpeciesMatchDto } from '../../models/identification.model';
import { SpeciesConfirmStepComponent } from './species-confirm-step.component';

const candidate = (n: number, score: number): PlantNetCandidateDto =>
  ({ scientificName: `Genus species${n}`, commonNames: [`Common ${n}`], score } as PlantNetCandidateDto);

const match = (over: Partial<SpeciesMatchDto>): SpeciesMatchDto =>
  ({
    matched: false, speciesId: null, scientificName: 'Genus species1', commonName: 'Common 1',
    candidates: [candidate(1, 0.4), candidate(2, 0.3), candidate(3, 0.2), candidate(4, 0.1)],
    bestMatch: null, switchToProject: null, autoConfirmable: false, plantNetVersion: null,
    ...over,
  } as SpeciesMatchDto);

describe('SpeciesConfirmStepComponent uncertain state', () => {
  const service = { getSpeciesMatch: jest.fn(), resolveSpecies: jest.fn() };
  const router = { navigate: jest.fn() };

  function render(m: SpeciesMatchDto): HTMLElement {
    service.getSpeciesMatch.mockReturnValue(of(m));
    const fixture = TestBed.createComponent(SpeciesConfirmStepComponent);
    fixture.componentInstance.identificationId = 7;
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  beforeEach(() => {
    localStorage.removeItem('plantpal.language');
    service.resolveSpecies.mockReset().mockReturnValue(of(match({})));
    router.navigate.mockReset();
    TestBed.configureTestingModule({
      imports: [SharedModule],
      declarations: [SpeciesConfirmStepComponent],
      providers: [
        { provide: IdentificationService, useValue: service },
        { provide: Router, useValue: router },
        { provide: AiErrorService, useValue: { notify: jest.fn() } },
      ],
      schemas: [NO_ERRORS_SCHEMA],
    });
  });

  afterEach(() => localStorage.removeItem('plantpal.language'));

  it('below the threshold shows notice, only three candidates with confidence, and guidance', () => {
    const el = render(match({ uncertain: true }));
    expect(el.querySelector('[data-testid="uncertain-notice"]')).toBeTruthy();
    const cards = el.querySelectorAll('.candidate-card');
    expect(cards).toHaveLength(3);
    expect(cards[0].textContent).toContain('Genus species1');
    expect(cards[0].textContent).toContain('40%');
    const guidance = el.querySelector('[data-testid="uncertain-guidance"]')?.textContent ?? '';
    expect(guidance).toMatch(/close-up of a leaf, flower or fruit/);
    expect(guidance).toMatch(/whole plant/);
    expect(guidance).toMatch(/good, even light/);
  });

  it('Scan again re-scans and navigates to the scan entry', () => {
    const el = render(match({ uncertain: true }));
    (el.querySelector('[data-testid="uncertain-rescan"]') as HTMLButtonElement).click();
    expect(service.resolveSpecies).toHaveBeenCalledWith(7, false);
    expect(router.navigate).toHaveBeenCalledWith(['/identify']);
  });

  it('at or above the threshold nothing uncertain renders and all candidates stay', () => {
    for (const flag of [false, undefined]) {
      const el = render(match({ uncertain: flag }));
      expect(el.querySelector('[data-testid="uncertain-notice"]')).toBeNull();
      expect(el.querySelector('[data-testid="uncertain-guidance"]')).toBeNull();
      expect(el.querySelectorAll('.candidate-card')).toHaveLength(4);
    }
  });

  it('renders the notice in French', () => {
    localStorage.setItem('plantpal.language', 'fr');
    // translate() reads the stored language through the LanguageService
    const { LanguageService } = jest.requireActual('../../../../shared/i18n/language.service');
    new LanguageService(document);
    const el = render(match({ uncertain: true }));
    expect(el.querySelector('[data-testid="uncertain-notice"]')?.textContent).toContain('Pour une meilleure photo');
    expect(el.querySelector('[data-testid="uncertain-rescan"]')?.textContent).toContain('Refaire une analyse');
  });
});
