const scheduleFormats = { single: 'Pool play + single elimination', double: 'Pool play + double elimination', roundRobin: 'Round robin' };
const slotMillis = minutes => minutes * 60000;
const assignedTeams = game => [game.homeTeamId, game.awayTeamId].filter(Boolean);
const overlaps = (a, b, fallback) =>
  a.scheduledTimeMillis < b.scheduledTimeMillis + slotMillis(b.slotMinutes || fallback) &&
  b.scheduledTimeMillis < a.scheduledTimeMillis + slotMillis(a.slotMinutes || fallback);

function scheduleBackToBack(games, fallback = 0) {
  const byTeam = new Map(), warnings = new Set();
  for (const game of [...games].sort((a, b) => a.scheduledTimeMillis - b.scheduledTimeMillis)) {
    for (const id of assignedTeams(game)) {
      const previous = byTeam.get(id);
      const duration = previous?.slotMinutes || fallback;
      if (previous && duration && game.scheduledTimeMillis < previous.scheduledTimeMillis + 2 * slotMillis(duration)) {
        warnings.add(previous.id);
        warnings.add(game.id);
      }
      byTeam.set(id, game);
    }
  }
  return warnings;
}

function buildTournamentWorkflow(tournament, config, existingBrackets) {
  const { format, start, slot, fieldIds, seedCount, poolSize } = config;
  const fields = tournament.fields.filter(field => fieldIds.includes(field.id));
  if (!scheduleFormats[format] || !Number.isFinite(start) || !Number.isInteger(slot) || slot < 1 ||
      !Number.isInteger(poolSize) || poolSize < 2 || !Number.isInteger(seedCount) || seedCount < 2 || !fields.length) {
    throw Error('Choose a valid format, kickoff, game slot, seed count and at least one field.');
  }
  const window = slotMillis(slot), games = [...tournament.games], brackets = { ...existingBrackets };
  const fieldUsage = new Map(fields.map(f => [f.id, 0]));
  const groups = tournament.categories.filter(c => tournament.teams.filter(t => t.categoryId === c.id).length >= 2);
  if (!groups.length) throw Error('Add at least two teams to the same division and category.');
  const freeSlot = (first, teams) => {
    for (let time = first, attempts = 0; attempts < 100000; time += window, attempts++) {
      const order = [...fields].sort((a, b) => fieldUsage.get(a.id) - fieldUsage.get(b.id));
      for (const field of order) {
        const candidate = { fieldId: field.id, scheduledTimeMillis: time, slotMinutes: slot };
        if (games.some(g => overlaps(candidate, g, slot) && g.fieldId === field.id)) continue;
        if (games.some(g => assignedTeams(g).some(id => teams.includes(id)) &&
          time < g.scheduledTimeMillis + slotMillis(g.slotMinutes || slot) + window &&
          g.scheduledTimeMillis < time + 2 * window)) continue;
        fieldUsage.set(field.id, fieldUsage.get(field.id) + 1);
        return candidate;
      }
    }
    throw Error('Could not find a free field and time.');
  };

  for (const category of groups) {
    if (games.some(g => g.categoryId === category.id && !g.builderBracket)) continue;
    const teams = tournament.teams.filter(t => t.categoryId === category.id);
    const count = format === 'roundRobin' ? 1 : Math.min(Math.ceil(teams.length / poolSize), Math.floor(teams.length / 2));
    for (let index = 0; index < count; index++) {
      const pool = teams.filter((_, teamIndex) => teamIndex % count === index);
      for (let i = 0; i < pool.length; i++) for (let j = i + 1; j < pool.length; j++) {
        const a = pool[i], b = pool[j], position = freeSlot(start, [a.id, b.id]);
        games.push({ ...gameRecord(tournament, a, b, { id: position.fieldId }, position.scheduledTimeMillis), ...position });
      }
    }
  }

  if (format !== 'roundRobin') {
    const playoffsStart = Math.max(start, ...games.filter(g => !g.builderBracket)
      .map(g => g.scheduledTimeMillis + slotMillis(g.slotMinutes || slot) + window));
    for (const category of groups) {
      if (brackets[category.id] || games.some(g => g.categoryId === category.id && g.builderBracket)) continue;
      const count = Math.min(seedCount, tournament.teams.filter(t => t.categoryId === category.id).length);
      const seeds = Array.from({ length: count }, (_, i) => 'seed:' + (i + 1));
      const bracket = { format, seeds, start: playoffsStart, slot, reserved: true, seeded: false,
        ...buildFormatGraph(format, seeds) };
      brackets[category.id] = bracket;
      for (const node of bracket.nodes) {
        if (node.inputs.some(ref => 'team' in ref && !ref.team)) continue;
        const parents = node.inputs.map(ref => bracket.nodes.find(parent => parent.key === ref.match));
        const first = Math.max(playoffsStart, ...parents.map(parent => (parent?.reservedAt ?? playoffsStart - 2 * window) + 2 * window));
        const position = freeSlot(first, []);
        const label = ref => ref.team ? 'Seed ' + ref.team.slice(5) :
          (ref.outcome === 'loser' ? 'Loser' : 'Winner') + ' of ' + bracket.nodes.find(parent => parent.key === ref.match).label;
        const id = uid('game');
        node.gameId = id;
        node.reservedAt = position.scheduledTimeMillis;
        games.push({ id, tournamentId: tournament.tournament.id, divisionId: category.divisionId,
          categoryId: category.id, ...position, homeTeamId: '', awayTeamId: '',
          homeTeamName: label(node.inputs[0]), awayTeamName: label(node.inputs[1]),
          reservedHomeLabel: label(node.inputs[0]), reservedAwayLabel: label(node.inputs[1]),
          builderBracket: category.id, builderFormat: format, reservation: true, status: 'SCHEDULED',
          updatedAtMillis: Date.now() });
      }
      const wireRef = ref => 'team' in ref ? ref.team || 'bye' :
        ref.outcome + ':' + (bracket.nodes.find(node => node.key === ref.match)?.gameId || '');
      for (const node of bracket.nodes.filter(node => node.gameId)) {
        const game = games.find(g => g.id === node.gameId);
        game.playoffSlot = {
          home: wireRef(node.inputs[0]), away: wireRef(node.inputs[1]), format,
          resetOf: bracket.nodes.find(n => n.key === node.resetOf)?.gameId || null, seeds: []
        };
      }
    }
  }
  return { games, brackets };
}

function canSeedPlayoffs(category) {
  const bracket = resultState().brackets[category];
  const qualifying = data.games.filter(g => g.categoryId === category && !g.builderBracket);
  return !scheduleLocked() && !!bracket?.reserved && !bracket.seeded && qualifying.length > 0 &&
    qualifying.every(g => g.status === 'COMPLETED' && resultState().reports[g.id]);
}

function seedPlayoffs(category) {
  if (!canSeedPlayoffs(category)) return;
  const bracket = resultState().brackets[category], ranked = standings(category);
  if (ranked.length < bracket.seeds.length) return toast('The division no longer has enough teams to seed this bracket.');
  const original = clone(bracket), originalGames = clone(data.games);
  const teams = ranked.slice(0, bracket.seeds.length).map(row => row.id);
  for (const node of bracket.nodes) for (const ref of node.inputs) {
    if (typeof ref.team === 'string' && ref.team.startsWith('seed:')) ref.team = teams[Number(ref.team.slice(5)) - 1];
  }
  bracket.seeds = teams;
  bracket.seeded = true;
  for (const game of data.games.filter(g => g.categoryId === category && g.playoffSlot)) game.playoffSlot.seeds = teams;
  syncBrackets(category);
  const errors = validate(data);
  if (errors.length) {
    resultState().brackets[category] = original;
    data.games = originalGames;
    return toast(errors[0]);
  }
  save();
  render();
}

function seedPlayoffsControl(category) {
  const bracket = resultState().brackets[category];
  if (!bracket?.reserved) return '';
  const ready = canSeedPlayoffs(category);
  return `<div class="row"><button class="yellow" ${ready ? '' : 'disabled'} onclick="seedPlayoffs(currentCategory())">Seed Playoffs</button>
    <small>${bracket.seeded ? 'Playoffs seeded.' : ready ? 'Qualifying games complete.' : 'Complete qualifying games and post their scores to enable seeding.'}</small></div>`;
}

function moveReservedGame(game) {
  modal('Move playoff matchup', `<label>Field<select name="field" required>${options(orderedFields(), game.fieldId)}</select></label>` +
    input('Kickoff (your local time)', 'time', localDate(game.scheduledTimeMillis), 'datetime-local', 'required'), f => {
    const time = new Date(f.time).getTime();
    if (!Number.isFinite(time) || localDate(time) !== f.time) throw Error('Choose a valid kickoff.');
    const moved = { ...game, fieldId: f.field, scheduledTimeMillis: time };
    const bracket = resultState().brackets[game.categoryId];
    const node = bracket?.nodes.find(n => n.gameId === game.id);
    if (node) {
      const parents = node.inputs.map(ref => bracket.nodes.find(n => n.key === ref.match));
      const dependents = bracket.nodes.filter(n => n.inputs.some(ref => ref.match === node.key));
      const lookup = n => data.games.find(g => g.id === n?.gameId);
      if (parents.some(p => lookup(p) && time < lookup(p).scheduledTimeMillis + slotMillis(bracket.slot)) ||
          dependents.some(n => lookup(n) && lookup(n).scheduledTimeMillis < time + slotMillis(bracket.slot))) {
        throw Error('Playoff games must follow their qualifying matchups.');
      }
    }
    const games = data.games.map(g => g.id === game.id ? moved : g);
    const errors = validate({ ...data, games });
    if (errors.length) throw Error(errors[0]);
    data.games = games;
  });
}
