// replay-engine plays a replay with a port of OpenBW and prints what happened in it as short JSON.
//
//	replay-engine -data <dir> [-every 2000] [-from F -to F] <replay>
package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"log"
	"os"
	"sort"
	"strings"

	"github.com/marianogappa/openbw-go"
)

type player struct {
	Name     string            `json:"name"`
	Race     string            `json:"race"`
	Build    []string          `json:"build"`
	Research []string          `json:"research"`
	Timeline []string          `json:"timeline"`
	Lost     map[string]string `json:"lost_to"`

	lost, lostNow map[string]int
	killers       map[string]map[string]int
}

type report struct {
	Map     string    `json:"map"`
	Frames  int32     `json:"frames"`
	Players []*player `json:"players"`
	Events  []string  `json:"events,omitempty"`
	// Orders to units that do not exist: many of them mean that the engine no longer follows the real game
	MissingUnits     int   `json:"missing_units"`
	FirstMissingUnit int32 `json:"first_missing_unit_frame"`
}

func short(t openbw.UnitType) string {
	name := t.Name()
	for _, race := range []string{"Terran ", "Protoss ", "Zerg "} {
		name = strings.TrimPrefix(name, race)
	}
	return name
}

func counts(m map[string]int) string {
	names := make([]string, 0, len(m))
	for n := range m {
		names = append(names, n)
	}
	sort.Slice(names, func(i, j int) bool {
		if m[names[i]] != m[names[j]] {
			return m[names[i]] > m[names[j]]
		}
		return names[i] < names[j]
	})
	for i, n := range names {
		names[i] = fmt.Sprintf("%d %s", m[n], n)
	}
	return strings.Join(names, ", ")
}

func (p *player) sample(g *openbw.Game, slot int8) {
	army, workers := map[string]int{}, 0
	for u := range g.Units() {
		if u.Owner != slot || !u.Completed || u.Dying || u.Hallucination {
			continue
		}
		info := g.UnitTypeInfo(u.Type)
		if info.Worker {
			workers++
		} else if !info.Building && info.Supply > 0 || strings.Contains(u.Type.Name(), "Turret") || strings.Contains(u.Type.Name(), "Bunker") {
			army[short(u.Type)]++
		}
	}
	s := g.Player(slot)
	line := fmt.Sprintf("%d: %g/%g supply, %d workers, %dm %dg", g.Frame(), s.SupplyUsed, s.SupplyMax, workers, s.Minerals, s.Gas)
	if len(army) > 0 {
		line += " | " + counts(army)
	}
	if len(p.lostNow) > 0 {
		line += " | lost " + counts(p.lostNow)
	}
	p.Timeline = append(p.Timeline, line)
	p.lostNow = map[string]int{}
}

func run(data, path string, every, from, to int32) (*report, error) {
	replay, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	files, err := openbw.LoadData(data)
	if err != nil {
		return nil, err
	}
	g, err := openbw.Open(replay, openbw.Options{Data: files, Kinds: openbw.DefaultKinds | openbw.KindCommandResult | openbw.KindTick, TickEvery: every})
	if err != nil {
		return nil, err
	}
	r := &report{Map: g.Header().MapName}
	bySlot := map[int8]*player{}
	for _, slot := range g.PlayingSlots() {
		p := &player{Name: g.Header().Slots[slot].Name, Race: g.Player(slot).Race.String(), Build: []string{}, Research: []string{}, Timeline: []string{},
			Lost: map[string]string{}, lost: map[string]int{}, lostNow: map[string]int{}, killers: map[string]map[string]int{}}
		bySlot[slot] = p
		r.Players = append(r.Players, p)
	}
	built := func(b *openbw.EventBase, owner int8, t openbw.UnitType) {
		if p := bySlot[owner]; p != nil && b.Frame > 0 && g.UnitTypeInfo(t).Building {
			p.Build = append(p.Build, fmt.Sprintf("%d %s", b.Frame, short(t)))
		}
	}
	note := func(b *openbw.EventBase, text string, args ...any) {
		if b.Frame >= from && b.Frame <= to {
			r.Events = append(r.Events, fmt.Sprintf("%d ", b.Frame)+fmt.Sprintf(text, args...))
		}
	}
	name := func(owner int8) string {
		if p := bySlot[owner]; p != nil {
			return p.Name
		}
		return "nobody"
	}
	for event := range g.Events() {
		switch e := event.(type) {
		case *openbw.UnitCreated:
			built(e.Base(), e.Owner, e.Type)
			if e.Frame > 0 && bySlot[e.Owner] != nil && e.Class == openbw.ClassNormal {
				note(e.Base(), "%s starts %s at %d,%d", name(e.Owner), short(e.Type), e.X, e.Y)
			}
		case *openbw.MorphStarted:
			built(e.Base(), e.Owner, e.Into)
			note(e.Base(), "%s starts %s", name(e.Owner), short(e.Into))
		case *openbw.ResearchStarted:
			if p := bySlot[e.Owner]; p != nil {
				p.Research = append(p.Research, fmt.Sprintf("%d %v", e.Frame, e.Research))
			}
		case *openbw.UnitDestroyed:
			p := bySlot[e.Owner]
			if p == nil || e.Class != openbw.ClassNormal || e.KillerOwner < 0 && e.Reason != openbw.ReasonDamage && e.Reason != openbw.ReasonCancelled {
				continue
			}
			unit, killer := short(e.Type), "unknown" // a mine or a Scourge, which die with their victim, or fire
			if e.Reason == openbw.ReasonCancelled {
				killer = "cancelled"
			} else if e.KillerType != openbw.UnitTypeNone {
				killer = short(e.KillerType)
			}
			p.lost[unit]++
			p.lostNow[unit]++
			if p.killers[unit] == nil {
				p.killers[unit] = map[string]int{}
			}
			p.killers[unit][killer]++
			note(e.Base(), "%s loses %s at %d,%d to %s", p.Name, unit, e.X, e.Y, killer)
		case *openbw.CommandResult:
			if e.MissingTags > 0 {
				if r.MissingUnits == 0 {
					r.FirstMissingUnit = e.Frame
				}
				r.MissingUnits += int(e.MissingTags)
			}
		case *openbw.Tick:
			for slot, p := range bySlot {
				p.sample(g, slot)
			}
		}
	}
	r.Frames = g.Frame()
	for slot, p := range bySlot {
		if r.Frames%every != 0 {
			p.sample(g, slot)
		}
		for unit, by := range p.killers {
			p.Lost[fmt.Sprintf("%d %s", p.lost[unit], unit)] = counts(by)
		}
	}
	return r, g.Err()
}

func main() {
	data := flag.String("data", "", "folder with the data files of the game")
	every := flag.Int("every", 2000, "frames between the lines of the timeline")
	from := flag.Int("from", 1, "first frame of the list of events")
	to := flag.Int("to", 0, "last frame of the list of events, 0 for no list")
	flag.Parse()
	r, err := run(*data, flag.Arg(0), int32(*every), int32(*from), int32(*to))
	if r != nil {
		if e := json.NewEncoder(os.Stdout).Encode(r); e != nil {
			log.Fatal(e)
		}
	}
	if err != nil {
		log.Fatal(err)
	}
}
