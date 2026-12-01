package main

import "strconv"

// Values in v1 are opaque byte strings: only equality matters. Go map keys compare the entire
// canonical Base64 string (including hash-collision resolution), so these symbols are injective,
// not truncated values or probabilistic digests. Empty present values remain distinct from nil.
// Validation runs on the original history first; the original input and its SHA are never changed.
func internValues(history History) (History, int) {
	symbols := map[string]string{}
	symbol := func(value string) string {
		if value == "" {
			return ""
		}
		if existing, ok := symbols[value]; ok {
			return existing
		}
		token := "value#" + strconv.Itoa(len(symbols)+1)
		symbols[value] = token
		return token
	}
	compact := history
	compact.Operations = make([]Operation, len(history.Operations))
	for i, original := range history.Operations {
		copy := original
		copy.Command.ValueBase64 = symbol(original.Command.ValueBase64)
		if original.Result != nil {
			result := *original.Result
			if original.Result.ValueBase64 != nil {
				value := symbol(*original.Result.ValueBase64)
				result.ValueBase64 = &value
			}
			copy.Result = &result
		}
		compact.Operations[i] = copy
	}
	return compact, len(symbols)
}
