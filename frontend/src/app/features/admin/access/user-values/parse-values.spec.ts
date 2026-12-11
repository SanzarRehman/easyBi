import { parseValues } from './user-values.component';

describe('parseValues', () => {
  it('splits lines and commas, trims, drops blanks and duplicates', () => {
    expect(parseValues(' B001\nB002, B003 ,,\n\nB001 ')).toEqual(['B001', 'B002', 'B003']);
    expect(parseValues('   ')).toEqual([]);
  });
});
