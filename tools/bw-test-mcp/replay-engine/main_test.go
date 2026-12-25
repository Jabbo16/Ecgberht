package main

import "testing"

func TestCountsPutsTheMostCommonFirst(t *testing.T) {
	if got := counts(map[string]int{"Marine": 2, "SCV": 17, "Goliath": 2}); got != "17 SCV, 2 Goliath, 2 Marine" {
		t.Fatal(got)
	}
}
