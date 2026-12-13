import { describe, expect, it } from 'vitest';
import { howItIsCarried, torsoRows, type Worn } from './equipment';

const shirt: Worn = { id: 's', displayName: 'Everyday shirt', bodyPosition: 'TORSO', layer: 'CLOTHING' };
const coat: Worn = { id: 'c', displayName: 'Hide coat', bodyPosition: 'TORSO', layer: 'OUTER' };

describe('#1170 a coat goes over the shirt', () => {
  it('shows the live pair in their own layers, not both inner', () => {
    const rows = torsoRows([shirt, coat]);
    expect(rows.outer).toBe('Hide coat');
    expect(rows.body).toBe('Everyday shirt');
    expect(rows.inner).toBe('Empty');
  });

  it('places every garment layer and keeps a non-garment at the torso visible', () => {
    const rows = torsoRows([
      { id: '1', displayName: 'Fibre wrap shirt', bodyPosition: 'TORSO', layer: 'INNER' },
      { id: '2', displayName: 'Bark cuirass', bodyPosition: 'TORSO', layer: 'PROTECTION' },
      { id: '3', displayName: 'Sling', bodyPosition: 'TORSO', layer: 'ATTACHED' },
      { id: '4', displayName: 'Cap', bodyPosition: 'HEAD', layer: 'CLOTHING' },
    ]);
    expect(rows).toEqual({ inner: 'Fibre wrap shirt', body: 'Sling', outer: 'Empty', protective: 'Bark cuirass' });
  });

  it('says a worn coat is worn, not carried directly', () => {
    expect(howItIsCarried({ id: 'c', containerId: null }, [shirt, coat])).toBe('Worn');
    expect(howItIsCarried({ id: 'k', containerId: null }, [{ id: 'k', displayName: 'Knife', bodyPosition: 'HAND_RIGHT', layer: 'ATTACHED' }])).toBe('Held in your right hand');
    expect(howItIsCarried({ id: 'p', containerId: null }, [{ id: 'p', displayName: 'Pouch', bodyPosition: 'WAIST', layer: 'ATTACHED' }])).toBe('Hung at your waist');
    expect(howItIsCarried({ id: 'x', containerId: null }, [shirt])).toBe('Carried directly');
    expect(howItIsCarried({ id: 'y', containerId: 'b' }, [shirt])).toBe('Stored inside a carried container');
  });
});
