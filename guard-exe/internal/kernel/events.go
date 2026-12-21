package kernel

import "sync"

type Event struct {
	Topic   string
	Payload any
}

type Handler func(Event)

// Bus is the only cross-feature notification channel. Features never call each
// other's concrete types directly; they publish what happened and consumers
// subscribe to what they care about.
type Bus struct {
	mu   sync.RWMutex
	subs map[string]map[int]Handler
	seq  int
}

func NewBus() *Bus {
	return &Bus{subs: map[string]map[int]Handler{}}
}

func (b *Bus) Subscribe(topic string, fn Handler) func() {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.seq++
	id := b.seq
	if b.subs[topic] == nil {
		b.subs[topic] = map[int]Handler{}
	}
	b.subs[topic][id] = fn
	return func() {
		b.mu.Lock()
		defer b.mu.Unlock()
		delete(b.subs[topic], id)
	}
}

func (b *Bus) Publish(topic string, payload any) {
	b.mu.RLock()
	handlers := make([]Handler, 0, len(b.subs[topic]))
	for _, fn := range b.subs[topic] {
		handlers = append(handlers, fn)
	}
	b.mu.RUnlock()
	ev := Event{Topic: topic, Payload: payload}
	for _, fn := range handlers {
		fn(ev)
	}
}
